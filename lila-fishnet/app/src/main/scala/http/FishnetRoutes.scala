package lila.fishnet
package http

import cats.*
import cats.effect.IO
import cats.syntax.all.*
import org.http4s.*
import org.http4s.circe.CirceEntityDecoder.*
import org.http4s.circe.CirceEntityEncoder.*
import org.http4s.dsl.Http4sDsl
import org.http4s.server.Router
import org.typelevel.log4cats.{ Logger, LoggerFactory }

final class FishnetRoutes(executor: Executor)(using LoggerFactory[IO]) extends Http4sDsl[IO]:

  given Logger[IO] = LoggerFactory[IO].getLoggerFromName("FishnetRoutes")

  private val prefixPath = "/fishnet"

  private val httpRoutes = HttpRoutes.of[IO]:

    case req @ POST -> Root / "acquire" =>
      req
        .decode[Fishnet.Acquire]: input =>
          acquire(input.fishnet.apikey)

    case req @ POST -> Root / "move" / WorkIdVar(id) =>
      req
        .decode[Fishnet.PostMove]: move =>
          executor.move(id, move.fishnet.apikey, move.move.bestmove)
            >> acquire(move.fishnet.apikey)

    // New: Evaluation endpoint for Caesar variant
    case req @ POST -> Root / "evaluate" =>
      req
        .decode[Fishnet.EvaluationRequest]: evalReq =>
          Logger[IO].info(s"Evaluation request received for game ${evalReq.gameId.value}") >>
            executor
              .requestEvaluation(org.lichess.fishnet.caesareval.GameId(evalReq.gameId.value), evalReq.fen, evalReq.depth)
              .map: evaluation =>
                Fishnet.EvaluationResponse(
                  fishnet = evalReq.fishnet,
                  gameId = evalReq.gameId,
                  evaluation = evaluation
                )
              .flatMap: response =>
                Ok(response)
        .handleErrorWith: e =>
          Logger[IO].error(s"Evaluation failed: ${e.getMessage}") >>
            InternalServerError(s"Evaluation failed: ${e.getMessage}")

    // New: Submit evaluation results from fishnet clients
    case req @ POST -> Root / "submit-evaluation" / WorkIdVar(id) =>
      req
        .decode[Fishnet.EvaluationSubmission]: submission =>
          handleEvaluationSubmission(id, submission)

  private def acquire(key: ClientKey): IO[Response[IO]] =
    executor
      .acquire(key)
      .flatMap(_.fold(NoContent())(task => Ok(task.toResponse)))
      .handleErrorWith(x => Logger[IO].error(x.getMessage) *> InternalServerError(x.getMessage.nn))

  private def handleEvaluationSubmission(taskId: WorkId, submission: Fishnet.EvaluationSubmission): IO[Response[IO]] =
    Logger[IO].info(s"Received evaluation submission for task $taskId") >>
      executor
        .submitEvaluation(taskId, submission.fishnet.apikey, submission.evaluation)
        .flatMap: _ =>
          Ok("Evaluation submitted successfully")
        .handleErrorWith: e =>
          Logger[IO].error(s"Evaluation submission failed: ${e.getMessage}") >>
            InternalServerError(s"Evaluation submission failed: ${e.getMessage}")

  val routes: HttpRoutes[IO] = Router(prefixPath -> httpRoutes)

object WorkIdVar:
  def unapply(str: String): Option[WorkId] =
    WorkId(str).some
