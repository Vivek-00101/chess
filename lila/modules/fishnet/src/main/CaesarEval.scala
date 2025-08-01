package lila.fishnet

import lila.core.id.GameId
import chess.{ Square, Color, Piece }
import chess.format.Fen
import chess.variant.CaesarVariantCompanion
import scala.concurrent.{ Future, Await }
import scala.concurrent.duration._
import scala.util.{ Success, Failure }
import chess.eval.Eval.{ Cp, Mate }
import scala.sys.process._
import java.io.{ BufferedWriter, OutputStreamWriter }

/**
 * Integration for evaluating win probability changes in the Caesar variant
 * This uses Fishnet/Stockfish for real evaluation
 */
final class CaesarEval(executor: Executor, stockfishPath: String):
  
  // Thread-local storage for current game ID
  private val currentGameIdStorage = new ThreadLocal[GameId]():
    override def initialValue(): GameId = GameId("")
  
  // Set the current game ID for the current thread
  def setCurrentGameId(gameId: GameId): Unit =
    currentGameIdStorage.set(gameId)
  
  // Get the current game ID from thread-local storage
  def getCurrentGameId: String =
    currentGameIdStorage.get().value
  
    // Check if a switch would be within the win probability threshold
  def isWithinThreshold(
      gameId: String,
      fenStr: String,
      square: Square,
      pieceColor: Color
): Boolean =
    System.out.println(s"[CaesarEval] isWithinThreshold called for game $gameId, square $square, color $pieceColor")
    
    // Add timeout for evaluation to prevent hanging individual evaluations
    val startTime = System.currentTimeMillis()
    val timeoutMs = 15000 // 15 seconds timeout per evaluation (allows more time for complex positions)
    
    try
      val fen = Fen.Full(fenStr)
      
      // Check timeout
      if (System.currentTimeMillis() - startTime > timeoutMs) {
        System.out.println(s"[CaesarEval] Timeout reached before current evaluation")
        return true // Allow switch if we timeout
      }
      
      // Get evaluation of current position using Stockfish
      val currentEval = getStockfishEvaluation(fen)
      System.out.println(s"[CaesarEval] Current position evaluation: $currentEval")
      
      // Check timeout again
      if (System.currentTimeMillis() - startTime > timeoutMs) {
        System.out.println(s"[CaesarEval] Timeout reached before switched evaluation")
        return true // Allow switch if we timeout
      }
      
      // Create switched position
      val switchedFen = createSwitchedPosition(fen, square, pieceColor)
      switchedFen match
        case Some(newFen) =>
          // Get evaluation of switched position using Stockfish
          val switchedEval = getStockfishEvaluation(newFen)
          System.out.println(s"[CaesarEval] Switched position evaluation: $switchedEval")
          
          // Calculate win probability change
          val currentWinProb = evaluationToWinProbability(currentEval)
          val switchedWinProb = evaluationToWinProbability(switchedEval)
          val change = Math.abs(switchedWinProb - currentWinProb)
          
          System.out.println(s"[CaesarEval] Win probability change: $change (current: $currentWinProb, switched: $switchedWinProb)")
          
          // Return true if change is within 10% threshold
          val withinThreshold = change <= 0.1
          System.out.println(s"[CaesarEval] Within threshold (10%): $withinThreshold")
          withinThreshold
        case None =>
          System.out.println(s"[CaesarEval] Could not create switched position, allowing switch")
          true
    catch
      case e: Exception => 
        System.out.println(s"[CaesarEval] Exception in isWithinThreshold: ${e.getMessage}, allowing switch")
        true

  // Get Stockfish evaluation of a position via Fishnet
  def getStockfishEvaluation(fen: Fen.Full): Option[Int] =
    try
      var evaluation: Option[Int] = None
      val processStartTime = System.currentTimeMillis()
      val processTimeoutMs = 10000 // 10 seconds for stockfish process (allows more time for deep evaluation)

      val process = Process(stockfishPath).run(
        new ProcessIO(
          stdin => {
            val writer = new BufferedWriter(new OutputStreamWriter(stdin))
            writer.write("uci\n")
            writer.write("isready\n")
            writer.write("ucinewgame\n")
            writer.write(s"position fen ${fen}\n")
            writer.write("eval\n") // Use eval command for direct evaluation
            writer.write("quit\n")
            writer.flush()
            writer.close()
          },
          stdout => {
            val source = scala.io.Source.fromInputStream(stdout)
            try
              for (line <- source.getLines()) {
                System.out.println(s"[CaesarEval] Stockfish output: $line") // Debug Stockfish output
                // Modern Stockfish eval command outputs "Final evaluation +0.07 (white side)"
                if (line.contains("Final evaluation") && line.contains("(white side)")) {
                  val evalRegex = "Final evaluation\\s+([+-]?\\d+\\.\\d+)".r
                  evalRegex.findFirstMatchIn(line) match {
                    case Some(m) =>
                      val evalScore = (m.group(1).toDouble * 100).toInt // Convert to centipawns
                      evaluation = Some(evalScore)
                    case None =>
                  }
                }
                // Alternative: Look for static evaluation lines
                else if (line.contains("Static evaluation") && line.contains("(white side)")) {
                  val evalRegex = "Static evaluation\\s+([+-]?\\d+\\.\\d+)".r
                  evalRegex.findFirstMatchIn(line) match {
                    case Some(m) =>
                      val evalScore = (m.group(1).toDouble * 100).toInt // Convert to centipawns
                      evaluation = Some(evalScore)
                    case None =>
                  }
                }
                // Fallback: Try older format for compatibility
                else if (line.startsWith("info depth") && line.contains("score cp")) {
                  val cpRegex = "score cp (-?\\d+)".r
                  cpRegex.findFirstMatchIn(line) match {
                    case Some(m) =>
                      evaluation = Some(m.group(1).toInt)
                    case None =>
                  }
                }
              }
            finally
              source.close()
          },
          stderr => scala.io.Source.fromInputStream(stderr).getLines().foreach(line => System.err.println(s"[CaesarEval] Stockfish Error: $line"))
        )
      )

      // CRITICAL FIX: Add timeout for process completion
      import scala.concurrent.{Future, Await, TimeoutException}
      import scala.concurrent.duration._
      import scala.concurrent.ExecutionContext.Implicits.global
      
      try {
        val exitCodeFuture = Future { process.exitValue() }
        val exitCode = Await.result(exitCodeFuture, processTimeoutMs.milliseconds)
        if (exitCode != 0) {
          System.err.println(s"[CaesarEval] Stockfish process exited with error code: $exitCode")
        }
      } catch {
        case _: TimeoutException =>
          System.err.println(s"[CaesarEval] Stockfish process timed out after ${processTimeoutMs}ms, destroying process")
          process.destroy()
          return getMaterialEvaluation(fen) // Fallback to material evaluation
      }
      
      // If we didn't get an evaluation from Stockfish, try material evaluation
      evaluation match {
        case Some(eval) => 
          System.out.println(s"[CaesarEval] Stockfish evaluation successful: $eval")
          Some(eval)
        case None => 
          System.out.println(s"[CaesarEval] Stockfish evaluation failed, falling back to material evaluation")
          getMaterialEvaluation(fen)
      }
    catch
      case e: Exception =>
        System.out.println(s"[CaesarEval] Error getting Stockfish evaluation: ${e.getMessage}")
        // Fallback to material evaluation if Stockfish fails
        getMaterialEvaluation(fen)

  // This method is now a fallback in case Stockfish evaluation fails
  private def getMaterialEvaluation(fen: Fen.Full): Option[Int] =
    try
      val game = chess.Game(chess.variant.Standard.some, Some(fen))
      val position = game.position
      
      // Simple material evaluation
      val whiteMaterial = position.piecesOf(Color.White).values.map(_.role).map(pieceValue).sum
      val blackMaterial = position.piecesOf(Color.Black).values.map(_.role).map(pieceValue).sum
      
      val eval = whiteMaterial - blackMaterial
      Some(eval)
    catch
      case e: Exception =>
        System.out.println(s"[CaesarEval] Error in material evaluation: ${e.getMessage}")
        None

  // Convert evaluation score to win probability (0.0 to 1.0)
  def evaluationToWinProbability(eval: Option[Int]): Double =
    eval match
      case Some(score) =>
        // Use sigmoid function to convert centipawn score to win probability
        // This is based on Stockfish's win rate model
        val k = 0.003 // Sensitivity parameter (similar to Stockfish's model)
        val whiteWinProb = 1.0 / (1.0 + Math.exp(-k * score))
        whiteWinProb
      case None => 0.5 // Neutral if no evaluation available

  // Create a position with a piece switched to the opposite color
  private def createSwitchedPosition(fen: Fen.Full, square: Square, pieceColor: Color): Option[Fen.Full] =
    try
      val game = chess.Game(chess.variant.Standard.some, Some(fen))
      val position = game.position
      position.pieceAt(square) match
        case Some(piece) =>
          // Create a new piece with the opposite color
          val newPiece = Piece(!piece.color, piece.role)
          // Place the new piece on the board
          val newBoard = position.board.discard(square).putOrReplace(newPiece, square)
          val newPosition = position.withBoard(newBoard)
          Some(chess.format.Fen.write(newPosition))
        case None => None
    catch
      case e: Exception =>
        System.out.println(s"[CaesarEval] Error creating switched position: ${e.getMessage}")
        None

  // Piece values for basic evaluation (in centipawns)
  private def pieceValue(role: chess.Role): Int = role match
    case chess.Pawn => 100
    case chess.Knight => 320
    case chess.Bishop => 330
    case chess.Rook => 500
    case chess.Queen => 900
    case chess.King => 20000

// On startup, register this instance:
object CaesarEval:
  def register(executor: Executor, stockfishPath: String): CaesarEval =
    val instance = new CaesarEval(executor, stockfishPath)
    // FIXED: Use thread-safe registration method
    chess.variant.CaesarVariantCompanion.setCaesarEvalClient(Some(instance.asCaesarEvalClient))
    System.out.println(s"[CaesarEval] CaesarEvalClient registered: ${chess.variant.CaesarVariantCompanion.caesarEvalClient.isDefined}")
    instance

// Make CaesarEval implement the simplified CaesarEvalClient interface
extension (eval: CaesarEval) {
  def asCaesarEvalClient: chess.variant.CaesarVariantCompanion.CaesarEvalClient = new chess.variant.CaesarVariantCompanion.CaesarEvalClient:
    def getCurrentGameId: String = eval.getCurrentGameId
    def isWithinThreshold(gameId: String, fen: String, square: Square, color: Color): Boolean =
      eval.isWithinThreshold(gameId, fen, square, color)
    def isWithinThresholdSubType(gameId: String, fen: String, squares: List[Square], colors: List[Color], switchSubType: String): Boolean =
      // FIXED: Implement subcategory evaluation
      switchSubType match
        case "doubleSide" | "DoubleSideSwitch" =>
          if (squares.size == 2 && colors.size == 2)
            val res1 = eval.isWithinThreshold(gameId, fen, squares(0), colors(0))
            val res2 = eval.isWithinThreshold(gameId, fen, squares(1), colors(1))
            res1 && res2
          else false
        case "singleSide" | "SingleSideSwitch" =>
          if (squares.nonEmpty && colors.nonEmpty)
            eval.isWithinThreshold(gameId, fen, squares.head, colors.head)
          else false
        case _ =>
          if (squares.nonEmpty && colors.nonEmpty)
            eval.isWithinThreshold(gameId, fen, squares.head, colors.head)
          else false
    
    // CRITICAL FIX: Add direct evaluation method for SimpleStockfishClient
    def calculateWinningProbability(fen: String, color: Color): Double =
      try
        val fenFull = chess.format.Fen.Full(fen)
        val evaluation = eval.getStockfishEvaluation(fenFull)
        val winProbability = eval.evaluationToWinProbability(evaluation)
        // Return probability for the requested color
        if (color == chess.Color.White) winProbability else (1.0 - winProbability)
      catch
        case e: Exception =>
          System.err.println(s"[CaesarEval] Error in calculateWinningProbability: ${e.getMessage}")
          0.5 // Neutral probability on error
} 
