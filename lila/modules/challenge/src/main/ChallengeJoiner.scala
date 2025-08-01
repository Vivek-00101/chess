package lila.challenge

import chess.format.Fen
import chess.variant.{ CaesarVariantCompanion, Variant, VariantCaesar }
import chess.variant.VariantCaesar.{ withCaesarData, caesarData }
import chess.{ Position, ByColor, Mode }

import lila.core.user.GameUser
import lila.game.{ Game, GameRepo, IdGenerator }
import lila.core.game.{ Player, Source }

final private class ChallengeJoiner(
    gameRepo: lila.game.GameRepo,
    userApi: lila.core.user.UserApi,
    onStart: lila.core.game.OnStart
)(using Executor):

  def apply(c: Challenge, destUser: GameUser): Fu[Either[String, Pov]] =
    gameRepo
      .exists(c.gameId)
      .flatMap:
        if _ then fuccess(Left("The challenge has already been accepted"))
        else
          c.challengerUserId
            .so(userApi.byIdWithPerf(_, c.perfType))
            .flatMap: origUser =>
              val game = ChallengeJoiner.createGame(c, origUser, destUser)
              gameRepo
                .insertDenormalized(game)
                .inject:
                  onStart.exec(game.id)
                  Right(Pov(game, !c.finalColor))

private object ChallengeJoiner:

  def createGame(
      c: Challenge,
      origUser: GameUser,
      destUser: GameUser
  ): Game =
    val (chessGame, state) = gameSetup(c.variant, c.timeControl, c.initialFen)
    val game = lila.core.game
      .newGame(
        chess = chessGame,
        players = ByColor: color =>
          lila.game.Player.make(color, if c.finalColor == color then origUser else destUser),
        mode = if chessGame.position.variant.fromPosition then Mode.Casual else c.mode,
        source = lila.core.game.Source.Friend,
        daysPerTurn = c.daysPerTurn,
        pgnImport = None,
        rules = c.rules
      )
      .withId(c.gameId)
      .pipe(addGameHistory(state))
      
    // Handle Caesar variant initialization
    val finalGame = if (game.variant == chess.variant.VariantCaesar) {
      lila.challenge.logger.info(s"[CAESAR-INIT] Initializing Caesar data for challenge game ${game.id}")
      lila.challenge.logger.info(s"[CAESAR-INIT] Challenge caesarMode: ${c.caesarMode}, caesarSwitchSubType: ${c.caesarSwitchSubType}")
      // Determine switch mode from challenge caesarMode parameter
      val switchMode = c.caesarMode match {
        case Some("MoveBasedSwitch") => CaesarVariantCompanion.MoveBasedSwitch
        case Some("TimeBasedSwitch") => CaesarVariantCompanion.TimeBasedSwitch
        case Some("PlayerInitiated") => CaesarVariantCompanion.PlayerInitiated
        case Some("RandomBasedSwitch") => CaesarVariantCompanion.RandomBasedSwitch
        case Some(invalid) => throw new IllegalArgumentException(s"Invalid switch mode: $invalid")
        case None => throw new IllegalArgumentException("Missing switch mode in challenge")
      }
      // Determine switch sub type from caesarSwitchSubType parameter
      val switchSubType = c.caesarSwitchSubType match {
        case Some("SingleSideSwitch") => CaesarVariantCompanion.SingleSideSwitch
        case Some("DoubleSideSwitch") => CaesarVariantCompanion.DoubleSideSwitch
        case Some(invalid) => throw new IllegalArgumentException(s"Invalid switch sub type: $invalid")
        case None => throw new IllegalArgumentException("Missing switch sub type in challenge")
      }
      lila.challenge.logger.info(s"[CAESAR-INIT] Selected switch mode: $switchMode, subType: $switchSubType")
      // Initialize Caesar data with the selected mode and subType
      val caesarData = CaesarVariantCompanion.CaesarData(
        switchMode = switchMode,
        blackTokens = 3,
        whiteTokens = 3,
        switchColor = Some(chess.Color.Black), // First switch will be Black's piece
        switchedPieces = Set.empty,
        playerInitiatedUsed = Set.empty,
        switchSubType = switchSubType // NEW
      )
      val updatedPosition = game.position.withCaesarData(caesarData)
      lila.challenge.logger.info(s"[CAESAR-INIT] Caesar data initialized: $caesarData")
      lila.challenge.logger.info(s"[CAESAR-INIT] Updated position has Caesar data: ${updatedPosition.caesarData.isDefined}")
      game.copy(chess = game.chess.copy(position = updatedPosition))
    } else {
      lila.challenge.logger.debug(s"[CAESAR-INIT] Not a Caesar variant game: ${game.variant}")
      game
    }
    
    finalGame.start

  def gameSetup(
      variant: Variant,
      tc: Challenge.TimeControl,
      initialFen: Option[Fen.Full]
  ): (chess.Game, Option[Position.AndFullMoveNumber]) =

    def makeChess(variant: Variant): chess.Game =
      chess.Game(position = Position(variant), clock = tc.realTime.map(_.toClock))

    val baseState = initialFen
      .ifTrue(variant.fromPosition || variant.chess960)
      .flatMap:
        Fen.readWithMoveNumber(variant, _)

    baseState.fold(makeChess(variant) -> none[Position.AndFullMoveNumber]): sp =>
      val game = chess.Game(
        position = sp.position,
        ply = sp.ply,
        startedAtPly = sp.ply,
        clock = tc.realTime.map(_.toClock)
      )
      if variant.fromPosition && Fen.write(game).isInitial then makeChess(chess.variant.Standard) -> none
      else game                                                                                   -> baseState

  def addGameHistory(position: Option[Position.AndFullMoveNumber])(game: Game): Game =
    position.fold(game): sp =>
      game.copy(
        chess = game.chess.copy(
          position = game.position.copy(history = sp.position.history),
          ply = sp.ply
        )
      )
