package lila.ws
package ipc

import chess.{ Color, Square }
import play.api.libs.json.*

// Messages from server to client
object CaesarClientIn:
  
  // Notify client that a piece is eligible for switching
  case class SwitchHighlight(gameId: Game.Id, squares: List[Square], color: Color, countdown: Int, switchSubType: String):
    def toClientIn = ClientIn.payload(
      "caesarSwitchHighlight",
      JsonString(Json.obj(
        "id" -> gameId.value,
        "squares" -> squares.map(_.key),
        "color" -> color.name,
        "countdown" -> countdown,
        "switchSubType" -> switchSubType
      ).toString)
    )
  
  // Notify client about available tokens
  case class TokensAvailable(gameId: Game.Id, white: Int, black: Int, whiteTokenClickedOrder: Option[List[Int]] = None, blackTokenClickedOrder: Option[List[Int]] = None):
    def toClientIn = ClientIn.payload(
      "caesarTokens",
      JsonString(Json.obj(
        "id" -> gameId.value,
        "whiteTokens" -> white,
        "blackTokens" -> black,
        "whiteTokenClickedOrder" -> whiteTokenClickedOrder.getOrElse(List(0, 0, 0)),
        "blackTokenClickedOrder" -> blackTokenClickedOrder.getOrElse(List(0, 0, 0))
      ).toString)
    )
  
  // Notify client that a piece has switched sides
  case class PieceSwitched(gameId: Game.Id, square: Square, color: Color):
    def toClientIn = ClientIn.payload(
      "caesarPieceSwitched",
      JsonString(Json.obj(
        "id" -> gameId.value,
        "square" -> square.key,
        "color" -> color.name
      ).toString)
    )
  
  // Notify client that a switch has been blocked by a token
  case class SwitchBlocked(gameId: Game.Id, square: Square, color: Color):
    def toClientIn = ClientIn.payload(
      "caesarSwitchBlocked",
      JsonString(Json.obj(
        "id" -> gameId.value,
        "square" -> square.key,
        "color" -> color.name
      ).toString)
    )

  // Timer sync response with countdown status
  case class TimerSync(gameId: Game.Id, countdown: Int, pieceColor: Option[Color]):
    def toClientIn = ClientIn.payload(
      "caesarTimerSync",
      JsonString(Json.obj(
        "id" -> gameId.value,
        "countdown" -> countdown,
        "pieceColor" -> pieceColor.map(_.name)
      ).toString)
    )

  // Notify client that no switch is available
  case class NoSwitchAvailable(gameId: Game.Id, message: String):
    def toClientIn = ClientIn.payload(
      "caesarNoSwitchAvailable",
      JsonString(Json.obj(
        "id" -> gameId.value,
        "message" -> message
      ).toString)
    )

// Messages from client to server are now moved to ClientOut.scala
object CaesarClientOut:
  // Reference to these classes which are now defined in ClientOut.scala
  type UseToken = ClientOut.CaesarUseToken
  type InitiateSwitch = ClientOut.CaesarInitiateSwitch
  type TimerSync = ClientOut.CaesarTimerSync

// Server-to-server messages for Caesar variant
object CaesarLilaIn:
  
  // Notify lila that a piece has switched sides
  case class PieceSwitched(gameId: Game.Id, square: Square, color: Color):
    def toLilaIn: LilaIn.Round = 
      LilaIn.RoundCaesarPieceSwitched(gameId, square, color)
  
  // Notify lila that a token has been used
  case class TokenUsed(gameId: Game.Id, color: Color, index: Int):
    def toLilaIn: LilaIn.Round = 
      LilaIn.RoundCaesarTokenUsed(gameId, color, index)
  
  // Notify lila that a player has initiated a switch
  case class PlayerInitiatedSwitch(gameId: Game.Id, color: Color):
    def toLilaIn: LilaIn.Round = 
      LilaIn.RoundCaesarPlayerInitiatedSwitch(gameId, color)
      
  // Request timer sync from lila
  case class TimerSync(gameId: Game.Id):
    def toLilaIn: LilaIn.Round = 
      LilaIn.RoundCaesarTimerSync(gameId)

// Server-to-server messages from lila to lila-ws
object CaesarLilaOut {
  
  // Start switch process
  case class StartSwitch(gameId: Game.Id, squares: List[String], color: String, countdown: Int, switchSubType: String)
  
  // Update tokens
  case class UpdateTokens(gameId: Game.Id, white: Int, black: Int)
  
  // Piece switched
  case class PieceSwitched(gameId: Game.Id, square: String, color: String)
  
  // Switch blocked
  case class SwitchBlocked(gameId: Game.Id, square: String, color: String)
  
  // Timer sync response
  case class TimerSync(gameId: Game.Id, countdown: Int, pieceColor: Option[String])
} 