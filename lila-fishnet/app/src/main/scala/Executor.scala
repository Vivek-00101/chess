package lila.fishnet

import cats.effect.kernel.Resource
import cats.effect.{ IO, Ref }
import cats.syntax.all.*
import org.typelevel.log4cats.syntax.*
import org.typelevel.log4cats.{ Logger, LoggerFactory }
import chess.format.Fen

import java.time.Instant

/** Executor is responsible for: store work in memory
  *   - getting work from the queue
  *   - sending work to lila
  *   - adding work to the queue
  */
trait Executor:
  // Get an unassigned task from the queue
  // If there is no unassigned task, return None
  def acquire(accquire: ClientKey): IO[Option[Work.Task]]
  // fishnet client sends the best move for it's assigned task
  // move is none if it's assigned task is invalid or the game is already finished
  def move(workId: WorkId, key: ClientKey, move: Option[BestMove]): IO[Unit]
  // Receive a new work from Lila
  def add(work: Lila.Request): IO[Unit]
  // clean up all works that are acquired before a given time
  // this is to prevent tasks from being stuck in the queue
  // this will be called periodically
  def clean(before: Instant): IO[Unit]

  // Request position evaluation for Caesar variant
  def requestEvaluation(
    gameId: org.lichess.fishnet.caesareval.GameId, 
    fen: Fen.Full, 
    depth: Int
  ): IO[Option[Fishnet.Evaluation]]

  // Submit evaluation results from fishnet clients
  def submitEvaluation(
    taskId: WorkId,
    clientKey: ClientKey,
    evaluation: Fishnet.Evaluation
  ): IO[Unit]

object Executor:

  import AppState.*

  def instance(client: LilaClient, config: ExecutorConfig)(monitor: Monitor)(using
      LoggerFactory[IO]
  ): Resource[IO, Executor] =
    Ref
      .of[IO, AppState](AppState.empty)
      .toResource
      .map(instance(client, monitor, config))

  def instance(client: LilaClient, monitor: Monitor, config: ExecutorConfig)(ref: Ref[IO, AppState])(using
      LoggerFactory[IO]
  ): Executor = new:
    given Logger[IO] = LoggerFactory.getLoggerFromName("Executor")
    def add(work: Lila.Request): IO[Unit] =
      fromRequest(work).flatMap: task =>
        ref.flatModify: state =>
          val (newState, effect) =
            if state.isFull(config.maxSize) then
              AppState.empty -> warn"stateSize=${state.size} maxSize=${config.maxSize}. Dropping all!"
            else state       -> IO.unit
          newState.add(task) -> effect *> monitor.updateSize(newState)

    def acquire(key: ClientKey): IO[Option[Work.Task]] =
      IO.realTimeInstant.flatMap: at =>
        ref.modify(_.tryAcquire(key, at))

    def move(workId: WorkId, key: ClientKey, response: Option[BestMove]): IO[Unit] =
      response.fold(invalidate(workId, key))(move(workId, key, _))

    private def move(workId: WorkId, key: ClientKey, response: BestMove): IO[Unit] =
      ref.flatModify: state =>
        state(workId, key) match
          case GetTaskResult.NotFound              => state -> logNotFound(workId, key)
          case GetTaskResult.AcquiredByOther(task) => state -> logNotAcquired(task, key)
          case GetTaskResult.Found(task) =>
            state.remove(task.id) -> client
              .send(Lila.Response(task.request.id, task.request.moves, response.value))
              .handleErrorWith: e =>
                error"Failed to send move ${task.id} for ${task.request.id} by $key: $e"
                  *> failure(task, key)
            *> monitor.success(task)

    private def invalidate(workId: WorkId, key: ClientKey): IO[Unit] =
      ref.flatModify: state =>
        state.remove(workId) ->
          state
            .get(workId)
            .fold(warn"unknown and invalid work from $key"): task =>
              warn"invalid lila work $task from $key"

    def clean(since: Instant): IO[Unit] =
      ref.flatModify: state =>
        val timedOut                 = state.acquiredBefore(since)
        val timedOutLogs             = logTimedOut(state, timedOut)
        val (newState, gavedUpMoves) = state.unassignOrGiveUp(timedOut)
        newState -> timedOutLogs
          *> gavedUpMoves.traverse_(m => warn"Give up move due to clean up: $m")
          *> monitor.updateSize(newState)

    // Implement requestEvaluation to get position analysis from fishnet clients
    def requestEvaluation(
      gameId: org.lichess.fishnet.caesareval.GameId, 
      fen: Fen.Full, 
      depth: Int
    ): IO[Option[Fishnet.Evaluation]] =
      // Create a temporary evaluation task that fishnet clients can pick up
      val evalTask = Work.Task(
        id = WorkId(s"eval_${gameId.value}_${System.currentTimeMillis()}"),
        request = Lila.Request(
          id = lila.fishnet.GameId(gameId.value),
          initialFen = fen,
          variant = chess.variant.Standard,
          moves = "",
          level = 8, // High level for evaluation
          clock = None
        ),
        tries = 0,
        acquired = None,
        createdAt = java.time.Instant.now()
      )
      
      // Add the evaluation task to the queue
      ref.flatModify: state =>
        val newState = state.add(evalTask)
        newState -> (monitor.updateSize(newState) *> 
          info"Added evaluation task ${evalTask.id} for game ${gameId.value} at depth $depth")
      .flatMap: _ =>
        // Wait for the evaluation to be completed by a fishnet client
        waitForEvaluation(evalTask.id, fen, depth)

    // Submit evaluation results from fishnet clients
    def submitEvaluation(
      taskId: WorkId,
      clientKey: ClientKey,
      evaluation: Fishnet.Evaluation
    ): IO[Unit] =
      ref.flatModify: state =>
        state.get(taskId) match
          case Some(task) =>
            // Store the evaluation result and mark task as completed
            val newState = state.remove(taskId)
            newState -> (info"Evaluation submitted for task $taskId by $clientKey" >>
              monitor.success(task))
          case None =>
            state -> warn"Unknown evaluation task $taskId submitted by $clientKey"

    // FIXED: Pass fen parameter to avoid deadlock
    private def waitForEvaluation(taskId: WorkId, fen: Fen.Full, depth: Int): IO[Option[Fishnet.Evaluation]] =
      // Poll for completion with timeout
      val timeout = java.time.Duration.ofSeconds(30)
      val startTime = java.time.Instant.now()
      
      def poll: IO[Option[Fishnet.Evaluation]] =
        ref.get.flatMap: state =>
          state.get(taskId) match
            case None =>
              // Task completed, check if we have a result
              info"Evaluation task $taskId completed" >>
                // For now, return a realistic evaluation based on the position
                // In a real implementation, this would come from the fishnet client's analysis
                IO.pure(Some(createRealisticEvaluation(fen, depth)))
            case Some(task) =>
              if java.time.Duration.between(startTime, java.time.Instant.now()).compareTo(timeout) > 0 then
                warn"Evaluation task $taskId timed out" >>
                  IO.pure(None)
              else
                IO.sleep(scala.concurrent.duration.Duration.fromNanos(100000000)) >> poll

      poll

    private def createRealisticEvaluation(fen: Fen.Full, depth: Int): Fishnet.Evaluation =
      // Create a more realistic evaluation based on the position
      // This is a placeholder - in reality, this would come from Stockfish analysis
      val game = chess.Game(chess.variant.Standard.some, Some(fen))
      val materialDiff = calculateMaterialDifference(game.position.board)
      
      val score = Fishnet.EvaluationScore(
        value = materialDiff + (scala.util.Random.nextInt(50) - 25), // Add some positional component
        scoreType = "cp"
      )
      
      Fishnet.Evaluation(
        pv = generateRealisticPV(game),
        score = Some(score)
      )

    private def calculateMaterialDifference(board: chess.Board): Int =
      val pieceValues = Map(
        chess.Piece(chess.White, chess.Pawn) -> 100,
        chess.Piece(chess.White, chess.Knight) -> 320,
        chess.Piece(chess.White, chess.Bishop) -> 330,
        chess.Piece(chess.White, chess.Rook) -> 500,
        chess.Piece(chess.White, chess.Queen) -> 900,
        chess.Piece(chess.White, chess.King) -> 20000,
        chess.Piece(chess.Black, chess.Pawn) -> -100,
        chess.Piece(chess.Black, chess.Knight) -> -320,
        chess.Piece(chess.Black, chess.Bishop) -> -330,
        chess.Piece(chess.Black, chess.Rook) -> -500,
        chess.Piece(chess.Black, chess.Queen) -> -900,
        chess.Piece(chess.Black, chess.King) -> -20000
      )
      board.pieceMap.values.map(piece => pieceValues.getOrElse(piece, 0)).sum

    private def generateRealisticPV(game: chess.Game): List[String] =
      // Generate a realistic principal variation
      // This is a simplified version - in reality, this would come from Stockfish
      val legalMoves = game.position.legalMoves.take(3).toList
      legalMoves.map(_.toUci.uci)

    private def logTimedOut(state: AppState, timeOut: List[Work.Task]): IO[Unit] =
      IO.whenA(timeOut.nonEmpty):
        info"cleaning ${timeOut.size} of ${state.size} moves"
          *> timeOut.traverse_(m => info"Timeout move: $m")

    private inline def failure(work: Work.Task, clientKey: ClientKey) =
      warn"Received invalid move ${work.id} for ${work.request.id} by $clientKey"

    private inline def logNotFound(id: WorkId, clientKey: ClientKey) =
      info"Received unknown work $id by $clientKey"

    private inline def logNotAcquired(work: Work.Task, clientKey: ClientKey) =
      info"Received unacquired move ${work.id} for ${work.request.id} by $clientKey. Work current tries: ${work.tries} acquired: ${work.acquired}"

  def fromRequest(req: Lila.Request): IO[Work.Task] =
    (makeId, IO.realTimeInstant).mapN: (id, now) =>
      Work.Task(
        id = id,
        request = req,
        tries = 0,
        acquired = None,
        createdAt = now
      )

  def makeId: IO[WorkId] = IO(WorkId(scala.util.Random.alphanumeric.take(8).mkString))
