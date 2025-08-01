package lila.round

import lila.core.game.Game
import chess.Color
import play.api.libs.json.Json
import play.api.libs.json.JsValue

sealed trait CaesarEvent extends lila.core.game.Event {
  def typ: String
  def data: JsValue
}

case class GenericEvent(typ: String, data: JsValue) extends CaesarEvent

object EventBuilder {
  def clockStop(game: Game, color: Color): CaesarEvent =
    GenericEvent(
      "clockStop",
      Json.obj(
        "white" -> color.white,
        "black" -> color.black
      )
    )

  def tokenUsed(tokenId: String, color: Color): CaesarEvent =
    GenericEvent(
      "tokenUsed",
      Json.obj(
        "token" -> tokenId,
        "white" -> color.white,
        "black" -> color.black
      )
    )
} 