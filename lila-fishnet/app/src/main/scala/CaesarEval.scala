package org.lichess.fishnet.caesareval

import cats.effect.IO
import cats.effect.unsafe.implicits.global
import cats.syntax.all.*
import chess.{ Square, Color, Piece }
import chess.format.Fen
import org.typelevel.log4cats.{ Logger, LoggerFactory }
import lila.fishnet.Executor
import lila.fishnet.Fishnet
import scala.concurrent.duration._

// Game ID type to match lila-fishnet
// Opaque type to prevent accidental usage of GameId from other contexts
opaque type GameId = String
object GameId:
  def apply(value: String): GameId = value
  extension (id: GameId) def value: String = id

/**
 * Integration for evaluating win probability changes in the Caesar variant
 * This is a simplified version that works with the existing scalachess version
 */
final class CaesarEval(executor: Executor)(using LoggerFactory[IO]):
  
  given Logger[IO] = LoggerFactory[IO].getLoggerFromName("CaesarEval")

  // Thread-local storage for current game ID
  private val currentGameIdStorage = new ThreadLocal[GameId]():
    override def initialValue(): GameId = GameId("")
  
  // Set the current game ID for the current thread
  def setCurrentGameId(gameId: GameId): Unit = {
    try {
    currentGameIdStorage.set(gameId)
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] setCurrentGameId failed: ${e.getMessage}")
    }
  }
  
  // Get the current game ID from thread-local storage
  def getCurrentGameId: String = {
    try {
    currentGameIdStorage.get().value
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] getCurrentGameId failed: ${e.getMessage}")
        ""
    }
  }
  
  // Check if a switch would be within the win probability threshold
  def isWithinThreshold(
      gameId: String,
      fenStr: String,
      square: Square,
      pieceColor: Color
  ): IO[Boolean] = {
    try {
    val fen = Fen.Full(fenStr)
    isWithinThresholdIO(GameId(gameId), fen, square, pieceColor)
        .timeout(5.seconds)
      .handleErrorWith: e =>
        Logger[IO].warn(s"Evaluation failed for game $gameId: ${e.getMessage}") >>
            IO.pure(true)
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] isWithinThreshold failed: ${e.getMessage}")
        IO.pure(true)
    }
  }

  // Evaluate the win probability before a piece switch
  def evaluateBeforeSwitch(
      gameId: GameId,
      fen: Fen.Full,
      squareToSwitch: Square
  ): IO[Option[WinProbability]] = {
    try {
    Logger[IO].info(s"Evaluating before switch for game $gameId at square $squareToSwitch") >>
      executor.requestEvaluation(gameId, fen, 15).map(_.map(convertEvalToWinProbability))
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] evaluateBeforeSwitch failed: ${e.getMessage}")
        IO.pure(None)
    }
  }

  // Evaluate the win probability after a hypothetical piece switch
  def evaluateAfterSwitch(
      gameId: GameId,
      fen: Fen.Full,
      squareToSwitch: Square,
      pieceColor: Color
  ): IO[Option[WinProbability]] = {
    try {
    createSwitchedFen(fen, squareToSwitch).flatMap { switchedFen =>
      switchedFen match
        case Some(newFen) =>
          Logger[IO].info(s"Evaluating after switch for game $gameId at square $squareToSwitch with color $pieceColor") >>
            executor.requestEvaluation(gameId, newFen, 15).map(_.map(convertEvalToWinProbability))
        case None =>
          Logger[IO].warn(s"Failed to create switched position for $gameId at $squareToSwitch") >>
            IO.pure(None)
      }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] evaluateAfterSwitch failed: ${e.getMessage}")
        IO.pure(None)
    }
    }

  // Determine if the switch would cause a win probability change greater than 10%
  def isWithinThresholdIO(
      gameId: GameId,
      fen: Fen.Full,
      squareToSwitch: Square,
      pieceColor: Color
  ): IO[Boolean] = {
    try {
    (evaluateBeforeSwitch(gameId, fen, squareToSwitch), 
     evaluateAfterSwitch(gameId, fen, squareToSwitch, pieceColor)).tupled.flatMap:
      case (Some(before), Some(after)) =>
        val change = Math.abs(after.white - before.white)
        Logger[IO].info(s"Game $gameId: Win probability change = $change (before: ${before.white}, after: ${after.white})") >>
            IO.pure(change <= 0.10)
      case _ =>
        Logger[IO].warn(s"Could not determine win probability change for $gameId") >>
            IO.pure(true)
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] isWithinThresholdIO failed: ${e.getMessage}")
        IO.pure(true)
    }
  }

  // New: Evaluate switch threshold for single or double side switch
  def isWithinThresholdSubType(
      gameId: String,
      fenStr: String,
      squares: List[Square],
      colors: List[Color],
      switchSubType: String
  ): IO[Boolean] = {
    try {
    switchSubType match
      case "doubleSide" | "DoubleSideSwitch" =>
        if (squares.size == 2 && colors.size == 2)
          (isWithinThreshold(gameId, fenStr, squares(0), colors(0)),
           isWithinThreshold(gameId, fenStr, squares(1), colors(1))).tupled.map:
            case (res1, res2) => res1 && res2
        else 
            IO.pure(false)
      case "singleSide" | "SingleSideSwitch" =>
        if (squares.nonEmpty && colors.nonEmpty)
          isWithinThreshold(gameId, fenStr, squares.head, colors.head)
        else 
          IO.pure(false)
      case _ =>
        if (squares.nonEmpty && colors.nonEmpty)
          isWithinThreshold(gameId, fenStr, squares.head, colors.head)
        else 
          IO.pure(false)
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] isWithinThresholdSubType failed: ${e.getMessage}")
        IO.pure(false)
    }
  }

  // Helper to create a Fen with a piece switched to the opposite color
  private def createSwitchedFen(
      fen: Fen.Full,
      square: Square
  ): IO[Option[Fen.Full]] = {
    IO {
      try {
        val game = chess.Game(chess.variant.Standard.some, Some(fen))
        game.position.board.pieceAt(square) match {
          case Some(piece) =>
            val newPiece = Piece(!piece.color, piece.role)
            val newBoard = game.position.board.putOrReplace(newPiece, square)
            val newGame = game.copy(position = game.position.copy(board = newBoard))
            Some(chess.format.Fen.write(newGame))
          case None => None
        }
      } catch {
        case _: Exception => None
      }
    }
  }

  // Convert evaluation score to win probability percentage
  private def convertEvalToWinProbability(eval: Fishnet.Evaluation): WinProbability = {
    try {
    val score = eval.score.getOrElse(Fishnet.EvaluationScore(0, "cp"))
    val cp = score.scoreType match
      case "cp" => score.value
      case "mate" => 
        if (score.value > 0) 10000 else -10000
      case _ => score.value
    val k = 0.5
    val whiteWinProb = 1.0 / (1.0 + Math.exp(-k * cp / 100.0))
    WinProbability(whiteWinProb)
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] convertEvalToWinProbability failed: ${e.getMessage}")
        WinProbability(0.5)
    }
  }

// Represents a win probability with values from 0 to 1 (0% to 100%)
case class WinProbability(white: Double):
  def black: Double = 1.0 - white

// On startup, register this instance:
object CaesarEval:
  def register(executor: Executor)(using LoggerFactory[IO]): CaesarEval = {
    try {
    val instance = new CaesarEval(executor)
    chess.variant.CaesarVariantCompanion.setCaesarEvalClient(Some(instance.asCaesarEvalClient))
    instance
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] CaesarEval.register failed: ${e.getMessage}")
        throw e
    }
  }

// Make CaesarEval implement the simplified CaesarEvalClient interface
extension (eval: CaesarEval) {
  def asCaesarEvalClient: chess.variant.CaesarVariantCompanion.CaesarEvalClient = 
    new chess.variant.CaesarVariantCompanion.CaesarEvalClient:
      def getCurrentGameId: String = {
        try {
          eval.getCurrentGameId
        } catch {
          case e: Exception =>
            println(s"[Caesar][Error] asCaesarEvalClient.getCurrentGameId failed: ${e.getMessage}")
            ""
        }
      }
      
      def isWithinThreshold(gameId: String, fen: String, square: Square, color: Color): Boolean = {
        try {
          eval.isWithinThreshold(gameId, fen, square, color).unsafeRunSync()
        } catch {
          case e: Exception =>
            println(s"[Caesar][Error] asCaesarEvalClient.isWithinThreshold failed: ${e.getMessage}")
            true
        }
      }
      
      def isWithinThresholdSubType(gameId: String, fen: String, squares: List[Square], colors: List[Color], switchSubType: String): Boolean = {
        try {
          eval.isWithinThresholdSubType(gameId, fen, squares, colors, switchSubType).unsafeRunSync()
        } catch {
          case e: Exception =>
            println(s"[Caesar][Error] asCaesarEvalClient.isWithinThresholdSubType failed: ${e.getMessage}")
            true
        }
      }
      
      def calculateWinningProbability(fen: String, color: Color): Double = {
        try {
          val fenFull = Fen.Full(fen)
          val dummySquare = Square.E4
          val gameId = GameId("dummy")
          
          eval.evaluateBeforeSwitch(gameId, fenFull, dummySquare).unsafeRunSync() match
            case Some(winProb) =>
              if (color == Color.White) winProb.white else winProb.black
            case None =>
              0.5
        } catch {
          case e: Exception =>
            System.err.println(s"[CAESAR] Error in calculateWinningProbability: ${e.getMessage}")
            0.5
        }
      }
} 