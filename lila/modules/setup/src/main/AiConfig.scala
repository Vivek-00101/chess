package lila.setup

import chess.format.Fen
import chess.variant.Variant
import chess.{ ByColor, Clock }
import chess.variant.{ CaesarVariantCompanion, VariantCaesar }
import chess.variant.VariantCaesar.{ withCaesarData, caesarData }
import scalalib.model.Days

import lila.core.game.{ Game, IdGenerator, NewGame, NewPlayer, Source }
import lila.core.user.GameUser
import lila.lobby.TriColor

case class AiConfig(
    variant: chess.variant.Variant,
    timeMode: TimeMode,
    time: Double,
    increment: Clock.IncrementSeconds,
    days: Days,
    level: Int,
    color: TriColor,
    fen: Option[Fen.Full] = None,
    caesarMode: Option[String] = None,
    caesarSwitchSubType: Option[String] = None
) extends Config
    with Positional
    with WithColor:

  val strictFen = true

  def >> = (variant.id, timeMode.id, time, increment, days, level, color.name, fen, caesarMode, caesarSwitchSubType).some

  private def game(user: GameUser)(using idGenerator: IdGenerator, newPlayer: NewPlayer): Fu[Game] =
    fenGame: chessGame =>
      lila.rating.PerfType(chessGame.position.variant, chess.Speed(chessGame.clock.map(_.config)))
      idGenerator.withUniqueId:
        // Handle Caesar variant initialization
        val finalChessGame = if (chessGame.variant == chess.variant.VariantCaesar) {
          lila.setup.logger.info(s"[CAESAR-INIT] Initializing Caesar data for AI game with mode: $caesarMode and subType: $caesarSwitchSubType")
          
          // Determine switch mode from caesarMode parameter
          val switchMode = caesarMode match {
            case Some("MoveBasedSwitch") => CaesarVariantCompanion.MoveBasedSwitch
            case Some("TimeBasedSwitch") => CaesarVariantCompanion.TimeBasedSwitch
            case Some("PlayerInitiated") => CaesarVariantCompanion.PlayerInitiated
            case Some("RandomBasedSwitch") => CaesarVariantCompanion.RandomBasedSwitch
            case Some(invalid) => throw new IllegalArgumentException(s"Invalid switch mode: $invalid")
            case None => throw new IllegalArgumentException("Missing switch mode in AI config")
          }
          // Determine switch sub type from caesarSwitchSubType parameter
          val switchSubType = caesarSwitchSubType match {
            case Some("SingleSideSwitch") => CaesarVariantCompanion.SingleSideSwitch
            case Some("DoubleSideSwitch") => CaesarVariantCompanion.DoubleSideSwitch
            case Some(invalid) => throw new IllegalArgumentException(s"Invalid switch sub type: $invalid")
            case None => throw new IllegalArgumentException("Missing switch sub type in AI config")
          }
          lila.setup.logger.info(s"[CAESAR-INIT] Selected switch mode: $switchMode, subType: $switchSubType")
          // Initialize Caesar data with the selected mode and subType
          val caesarData = CaesarVariantCompanion.CaesarData(
            switchMode = switchMode,
            blackTokens = 3,
            whiteTokens = 3,
            switchColor = Some(chess.Color.Black), // First switch will be Black's piece
            switchedPieces = Set.empty,
            playerInitiatedUsed = Set.empty,
            switchSubType = switchSubType
          )
          val updatedPosition = chessGame.position.withCaesarData(caesarData)
          lila.setup.logger.info(s"[CAESAR-INIT] Caesar data initialized: $caesarData")
          lila.setup.logger.info(s"[CAESAR-INIT] Updated position has Caesar data: ${updatedPosition.caesarData.isDefined}")
          chessGame.copy(position = updatedPosition)
        } else {
          lila.setup.logger.debug(s"[CAESAR-INIT] Not a Caesar variant game: ${chessGame.variant}")
          chessGame
        }
        
        lila.core.game
          .newGame(
            chess = finalChessGame,
            players = ByColor: c =>
              if creatorColor == c
              then newPlayer(c, user)
              else newPlayer.anon(c, level.some),
            mode = chess.Mode.Casual,
            source = if finalChessGame.position.variant.fromPosition then Source.Position else Source.Ai,
            daysPerTurn = makeDaysPerTurn,
            pgnImport = None
          )
          .start

  def pov(user: GameUser)(using IdGenerator, NewPlayer) = game(user).dmap { Pov(_, creatorColor) }

  def timeControlFromPosition =
    timeMode != TimeMode.RealTime || variant != chess.variant.FromPosition || time >= 1

object AiConfig extends BaseConfig:

  def from(
      v: Variant.Id,
      tm: Int,
      t: Double,
      i: Clock.IncrementSeconds,
      d: Days,
      level: Int,
      c: String,
      fen: Option[Fen.Full],
      caesarMode: Option[String] = None,
      caesarSwitchSubType: Option[String] = None
  ) =
    new AiConfig(
      variant = chess.variant.Variant.orDefault(v),
      timeMode = TimeMode(tm).err(s"Invalid time mode $tm"),
      time = t,
      increment = i,
      days = d,
      level = level,
      color = TriColor(c).err("Invalid color " + c),
      fen = fen,
      caesarMode = caesarMode,
      caesarSwitchSubType = caesarSwitchSubType
    )

  val default = AiConfig(
    variant = variantDefault,
    timeMode = TimeMode.Unlimited,
    time = 5d,
    increment = Clock.IncrementSeconds(8),
    days = Days(2),
    level = 1,
    color = TriColor.default
  )

  val levels = (1 to 8).toList

  val levelChoices = levels.map { l =>
    (l.toString, l.toString, none)
  }

  import lila.db.BSON
  import lila.db.dsl.{ *, given }

  private[setup] given BSON[AiConfig] with

    def reads(r: BSON.Reader): AiConfig =
      AiConfig(
        variant = Variant.idOrDefault(r.getO[Variant.Id]("v")),
        timeMode = TimeMode.orDefault(r.int("tm")),
        time = r.double("t"),
        increment = r.get("i"),
        days = r.get("d"),
        level = r.int("l"),
        color = TriColor.White,
        fen = r.getO[Fen.Full]("f").filter(_.value.nonEmpty)
      )

    def writes(w: BSON.Writer, o: AiConfig) =
      $doc(
        "v"  -> o.variant.id,
        "tm" -> o.timeMode.id,
        "t"  -> o.time,
        "i"  -> o.increment,
        "d"  -> o.days,
        "l"  -> o.level,
        "f"  -> o.fen
      )
