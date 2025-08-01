package lila.round

import chess.{ Color, Square }
import play.api.libs.json.*
import play.api.libs.json.Writes
import play.api.libs.json.OWrites
import lila.game.{ Event, Game, GameId }
import lila.core.socket.{ protocol as P, makeMessage }
implicit val jsObjectOWrites: OWrites[JsObject] = OWrites { o => o }

object Protocol:
  object In:
    case class CaesarEventReady(gameId: GameId, traceId: String) extends P.In
    case class CaesarTokenDecision(gameId: GameId, traceId: String, tokenUsed: Boolean) extends P.In
    case class CaesarEventComplete(gameId: String, traceId: String, tokenUsed: Boolean) extends P.In
    case class CaesarTokenUsed(gameId: GameId, color: Color, index: Int) extends P.In
    
    val reader: P.In.Reader =
      // ... existing cases ...
      case P.RawMsg("r/caesar-event-ready", raw) =>
        raw.get(2) { arr => arr match {
          case Array(gameId, traceId) =>
            Some(CaesarEventReady(GameId(gameId), traceId))
          case _ => None
        }}
      case P.RawMsg("r/caesar-token-decision", raw) =>
        raw.get(3) { arr => arr match {
          case Array(gameId, traceId, tokenUsedStr) =>
            Some(CaesarTokenDecision(GameId(gameId), traceId, tokenUsedStr.toBoolean))
          case _ => None
        }}
      case P.RawMsg("r/caesar-token", raw) =>
        raw.get(2) { arr => arr match {
          case Array(gameId, colorStr) =>
            (for {
              color <- if colorStr == "w" then Some(chess.White) else if colorStr == "b" then Some(chess.Black) else None
            } yield CaesarTokenUsed(GameId(gameId), color, 0)).orElse {
              None
            }
          case _ => None
        }}

  object Out:
    def caesarEvent(gameId: GameId, data: JsObject) =
      makeMessage("caesar", data.deepMerge(Json.obj("gameId" -> gameId.value)))
    
    def caesarSwitchBlocked(
      gameId: GameId,
      color: Color,
      index: Int,
      whiteTokenClickedOrder: Seq[Int],
      blackTokenClickedOrder: Seq[Int]
    ) =
      makeMessage("caesarSwitchBlocked", Json.obj(
          "gameId" -> gameId.value,
          "color" -> color.name,
          "index" -> index,
          "whiteTokenClickedOrder" -> whiteTokenClickedOrder,
          "blackTokenClickedOrder" -> blackTokenClickedOrder
      ))

    def caesarTokenUpdate(
      gameId: GameId,
      whiteTokens: Int,
      blackTokens: Int,
      whiteTokenClickedOrder: Seq[Int],
      blackTokenClickedOrder: Seq[Int]
    ) =
      s"caesar/token-update $gameId $whiteTokens $blackTokens ${whiteTokenClickedOrder.mkString(",")} ${blackTokenClickedOrder.mkString(",")}"
    
    def caesarCountdownStarted(gameId: GameId, square: Square, countdown: Int, pieceColor: Color) =
      makeMessage("caesarCountdownStarted", Json.obj(
          "gameId" -> gameId.value,
          "square" -> square.key,
          "countdown" -> countdown,
          "pieceColor" -> pieceColor.name
      ))
    
    def caesarEventStart(gameId: GameId, data: JsObject) =
      makeMessage("caesar_event_start", data.deepMerge(Json.obj("gameId" -> gameId.value)))
    
    def caesarEventCountdown(gameId: GameId, data: JsObject) =
      makeMessage("caesar_event_countdown", data.deepMerge(Json.obj("gameId" -> gameId.value)))
    
    def switchComplete(gameId: GameId, data: JsObject) =
      makeMessage("switch_complete", data.deepMerge(Json.obj("gameId" -> gameId.value)))
    
    def tokenUsedNoSwitch(gameId: GameId, data: JsObject) =
      makeMessage("token_used_no_switch", data.deepMerge(Json.obj("gameId" -> gameId.value))) 
    
    def caesarNoSwitchAvailable(gameId: GameId, message: String) =
      makeMessage("caesarNoSwitchAvailable", Json.obj(
          "gameId" -> gameId.value,
          "message" -> message
      )) 

    def caesarTokenRejected(
      gameId: GameId,
      color: Color,
      reason: String
    ): JsObject =
      makeMessage("caesarTokenRejected", Json.obj(
          "gameId" -> gameId.value,
          "color" -> color.name,
          "reason" -> reason
      )) 