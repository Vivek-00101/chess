package lila.ws

import cats.effect.IO
import chess.{ Color, Square }

import ipc._

/**
 * Handles Caesar chess variant specific events and websocket messages
 */
object CaesarHandler:

  // Parse messages from lila
  def in(msg: String): Option[CaesarMessage] =
    try
      msg.split(" ", 5) match
        case Array("startSwitch", gameId, colorStr, squaresJson, switchSubType) =>
          for {
            color <- Color.fromName(colorStr)
            squares = parseSquares(squaresJson)
          } yield StartSwitch(Game.Id(gameId), squares, color, 10, switchSubType) // 10 second countdown
        case Array("startSwitch", gameId, colorStr, squaresJson) =>
          for {
            color <- Color.fromName(colorStr)
            squares = parseSquares(squaresJson)
          } yield StartSwitch(Game.Id(gameId), squares, color, 10, "DoubleSideSwitch") // Default if not provided
        
        case Array("updateTokens", gameId, whiteTokens, blackTokens) =>
          for {
            white <- whiteTokens.toIntOption
            black <- blackTokens.toIntOption
          } yield UpdateTokens(Game.Id(gameId), white, black)
        
        case Array("pieceSwitched", gameId, squareKey, colorStr) =>
          for {
            square <- Square.fromKey(squareKey)
            color <- Color.fromName(colorStr)
          } yield PieceSwitched(Game.Id(gameId), square, color)
        
        case Array("switchBlocked", gameId, squareKey, colorStr) =>
          for {
            square <- Square.fromKey(squareKey)
            color <- Color.fromName(colorStr)
          } yield SwitchBlocked(Game.Id(gameId), square, color)
          
        case Array("timerSync", gameId, countdownStr, pieceColorStr) =>
          for {
            countdown <- countdownStr.toIntOption
            pieceColor = if (pieceColorStr == "-") None else Color.fromName(pieceColorStr)
          } yield TimerSync(Game.Id(gameId), countdown, pieceColor)
        
        case _ => None
    catch
      case e: Exception =>
        println(s"[Caesar][Error] CaesarHandler.in failed: ${e.getMessage}")
        None
  
  // Handle incoming messages from lila
  def handle(msg: CaesarMessage, clientIn: ClientIn => Unit): Unit =
    try
      msg match
        case StartSwitch(gameId, squares, color, countdown, switchSubType) =>
          clientIn(CaesarClientIn.SwitchHighlight(gameId, squares, color, countdown, switchSubType).toClientIn)
        
        case UpdateTokens(gameId, white, black) =>
          clientIn(CaesarClientIn.TokensAvailable(gameId, white, black, Some(List(0, 0, 0)), Some(List(0, 0, 0))).toClientIn)
        
        case PieceSwitched(gameId, square, color) =>
          clientIn(CaesarClientIn.PieceSwitched(gameId, square, color).toClientIn)
        
        case SwitchBlocked(gameId, square, color) =>
          clientIn(CaesarClientIn.SwitchBlocked(gameId, square, color).toClientIn)
          
        case TimerSync(gameId, countdown, pieceColor) =>
          clientIn(CaesarClientIn.TimerSync(gameId, countdown, pieceColor).toClientIn)
    catch
      case e: Exception =>
        println(s"[Caesar][Error] CaesarHandler.handle failed: ${e.getMessage}")
  
  // Handle client messages (from browser to server)
  def clientOutHandler(
      msg: ClientMsg,
      gameId: Game.Id,
      lilaIn: LilaIn.Round => IO[Unit]
  ): IO[ClientIn] =
    try
      msg match
        case CaesarClientOut.UseToken(gId, color, index) if gId == gameId =>
          lilaIn(CaesarLilaIn.TokenUsed(gameId, color, index).toLilaIn).as(ClientIn.Ack(None))
        
        case CaesarClientOut.InitiateSwitch(gId, color) if gId == gameId =>
          lilaIn(CaesarLilaIn.PlayerInitiatedSwitch(gameId, color).toLilaIn).as(ClientIn.Ack(None))
          
        case CaesarClientOut.TimerSync(gId) if gId == gameId =>
          lilaIn(CaesarLilaIn.TimerSync(gameId).toLilaIn).as(ClientIn.Ack(None))
        
        case _ => IO.pure(ClientIn.Ack(None))
    catch
      case e: Exception =>
        println(s"[Caesar][Error] CaesarHandler.clientOutHandler failed: ${e.getMessage}")
        IO.pure(ClientIn.Ack(None))
  
  // Helper to parse a list of squares from JSON
  private def parseSquares(squaresJson: String): List[Square] =
    try
      import io.circe.parser._
      parse(squaresJson).toOption.flatMap(_.asArray).map { array =>
        array.flatMap { json =>
          json.asString.flatMap(Square.fromKey)
        }.toList
      }.getOrElse(Nil)
    catch
      case e: Exception =>
        println(s"[Caesar][Error] parseSquares failed: ${e.getMessage}")
        Nil
  
  // Message types for internal handling
  sealed trait CaesarMessage
  case class StartSwitch(gameId: Game.Id, squares: List[Square], color: Color, countdown: Int, switchSubType: String) extends CaesarMessage
  case class UpdateTokens(gameId: Game.Id, white: Int, black: Int) extends CaesarMessage
  case class PieceSwitched(gameId: Game.Id, square: Square, color: Color) extends CaesarMessage
  case class SwitchBlocked(gameId: Game.Id, square: Square, color: Color) extends CaesarMessage
  case class TimerSync(gameId: Game.Id, countdown: Int, pieceColor: Option[Color]) extends CaesarMessage 