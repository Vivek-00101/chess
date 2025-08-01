package lila.lobby

import chess.{ Position, ByColor, Game as ChessGame }
import chess.variant.VariantCaesar.{ withCaesarData, caesarData }

import lila.core.socket.Sri
import lila.core.user.{ GameUsers, WithPerf }

final private class Biter(
    userApi: lila.core.user.UserApi,
    gameRepo: lila.core.game.GameRepo,
    newPlayer: lila.core.game.NewPlayer
)(using Executor)(using idGenerator: lila.core.game.IdGenerator):

  def apply(hook: Hook, sri: Sri, user: Option[LobbyUser]): Fu[JoinHook] =
    if canJoin(hook, user)
    then join(hook, sri, user)
    else fufail(s"$user cannot bite hook $hook")

  def apply(seek: Seek, user: LobbyUser): Fu[JoinSeek] =
    if canJoin(seek, user)
    then join(seek, user)
    else fufail(s"$user cannot join seek $seek")

  private def join(hook: Hook, sri: Sri, lobbyUserOption: Option[LobbyUser]): Fu[JoinHook] =
    for
      users <- userApi.gamePlayersAny(ByColor(lobbyUserOption.map(_.id), hook.userId), hook.perfType)
      (joiner, owner) = users.toPair
      ownerColor <- assignCreatorColor(owner, joiner, hook.color)
      game <- idGenerator.withUniqueId:
        makeGame(
          hook,
          ownerColor.fold(ByColor(owner, joiner), ByColor(joiner, owner))
        )
      _ <- gameRepo.insertDenormalized(game)
    yield
      lila.mon.lobby.hook.join.increment()
      JoinHook(sri, hook, game, ownerColor)

  private def join(seek: Seek, lobbyUser: LobbyUser): Fu[JoinSeek] =
    for
      users <- userApi
        .gamePlayersLoggedIn(ByColor(lobbyUser.id, seek.user.id), seek.perfType)
        .orFail(s"No such seek users: $seek")
      (joiner, owner) = users.toPair
      ownerColor <- assignCreatorColor(owner.some, joiner.some, TriColor.Random)
      game <- idGenerator.withUniqueId:
        makeGame(
          seek,
          ownerColor.fold(ByColor(owner, joiner), ByColor(joiner, owner)).map(some)
        )
      _ <- gameRepo.insertDenormalized(game)
    yield JoinSeek(joiner.id, seek, game, ownerColor)

  private def assignCreatorColor(
      creator: Option[WithPerf],
      joiner: Option[WithPerf],
      color: TriColor
  ): Fu[Color] =
    color match
      case TriColor.Random => userApi.firstGetsWhite(creator.map(_.id), joiner.map(_.id)).map(Color.fromWhite)
      case fixed =>
        creator.map(_.id).foreach(userApi.incColor(_, fixed.resolve()))
        fuccess(fixed.resolve())

  private def makeGame(hook: Hook, users: GameUsers) = 
    val baseChessGame = ChessGame(
      position = Position(hook.realVariant),
      clock = hook.clock.toClock.some
    )
    
    val finalChessGame = if hook.realVariant.name == "Caesar" then
      import chess.variant.CaesarVariantCompanion._
      logger.info(s"[CAESAR-INIT] Initializing Caesar data for lobby hook game with variant ${hook.realVariant.name}")
      // Initialize Caesar data - use Time-based switch mode for better testing
      val switchSubType = hook.caesarSwitchSubType match {
        case Some("SingleSideSwitch") => SingleSideSwitch
        case Some("DoubleSideSwitch") => DoubleSideSwitch
        case Some(invalid) => throw new IllegalArgumentException(s"Invalid switch sub type: $invalid")
        case None => throw new IllegalArgumentException("Missing switch sub type in hook")
      }
      val defaultCaesarData = CaesarData(
        switchMode = TimeBasedSwitch,
        blackTokens = 3,
        whiteTokens = 3,
        switchColor = Some(chess.Color.Black),
        switchedPieces = Set.empty,
        playerInitiatedUsed = Set.empty,
        switchSubType = switchSubType
      )
      val updatedPosition = baseChessGame.position.withCaesarData(defaultCaesarData)
      logger.info(s"[CAESAR-INIT] Caesar data initialized: $defaultCaesarData")
      logger.info(s"[CAESAR-INIT] Updated position has Caesar data: ${updatedPosition.caesarData.isDefined}")
      baseChessGame.copy(position = updatedPosition)
    else baseChessGame
    
    lila.core.game
      .newGame(
        chess = finalChessGame,
        players = users.mapWithColor(newPlayer.apply),
        mode = hook.realMode,
        source = lila.core.game.Source.Lobby,
        pgnImport = None
      )
      .start

  private def makeGame(seek: Seek, users: GameUsers) = 
    val baseChessGame = ChessGame(
      position = Position(seek.realVariant),
      clock = none
    )
    
    val finalChessGame = if seek.realVariant.name == "Caesar" then
      import chess.variant.CaesarVariantCompanion._
      logger.info(s"[CAESAR-INIT] Initializing Caesar data for lobby seek game with variant ${seek.realVariant.name}")
      // Initialize Caesar data - use Move-based switch mode for correspondence games
      val switchSubType = seek.caesarSwitchSubType match {
        case Some("SingleSideSwitch") => SingleSideSwitch
        case Some("DoubleSideSwitch") => DoubleSideSwitch
        case Some(invalid) => throw new IllegalArgumentException(s"Invalid switch sub type: $invalid")
        case None => throw new IllegalArgumentException("Missing switch sub type in seek")
      }
      val defaultCaesarData = CaesarData(
        switchMode = MoveBasedSwitch,
        blackTokens = 3,
        whiteTokens = 3,
        switchColor = Some(chess.Color.Black),
        switchedPieces = Set.empty,
        playerInitiatedUsed = Set.empty,
        switchSubType = switchSubType
      )
      val updatedPosition = baseChessGame.position.withCaesarData(defaultCaesarData)
      logger.info(s"[CAESAR-INIT] Caesar data initialized: $defaultCaesarData")
      logger.info(s"[CAESAR-INIT] Updated position has Caesar data: ${updatedPosition.caesarData.isDefined}")
      baseChessGame.copy(position = updatedPosition)
    else baseChessGame
    
    lila.core.game
      .newGame(
        chess = finalChessGame,
        players = users.mapWithColor(newPlayer.apply),
        mode = seek.realMode,
        source = lila.core.game.Source.Lobby,
        daysPerTurn = seek.daysPerTurn,
        pgnImport = None
      )
      .start

  def canJoin(hook: Hook, user: Option[LobbyUser]): Boolean =
    hook.isAuth == user.isDefined && user.forall: u =>
      u.lame == hook.lame &&
        !hook.userId.contains(u.id) &&
        !hook.userId.so(u.blocking.value.contains) &&
        !hook.user.so(_.blocking).value.contains(u.id) &&
        hook.ratingRangeOrDefault.contains(u.ratingAt(hook.perfType))

  def canJoin(seek: Seek, user: LobbyUser): Boolean =
    seek.user.id != user.id &&
      (user.lame == seek.user.lame) &&
      !(user.blocking.value contains seek.user.id) &&
      !(seek.user.blocking.value contains user.id) &&
      seek.realRatingRange.forall:
        _.contains(user.ratingAt(seek.perfType))

  def showHookTo(hook: Hook, member: LobbySocket.Member): Boolean =
    hook.sri == member.sri || canJoin(hook, member.user)
