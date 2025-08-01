package lila.round

import akka.actor.{ Cancellable, CoordinatedShutdown, Scheduler }
import chess.format.Uci
import chess.{ Black, Centis, Color, MoveMetrics, Speed, White }
import play.api.libs.json.*
import reactivemongo.api.Cursor
import scalalib.actor.AsyncActorConcMap

import lila.chat.BusChan
import lila.common.Json.given
import lila.common.{ Bus, Lilakka }
import lila.core.game.TvSelect
import lila.core.net.IpAddress
import lila.core.round.*
import lila.core.socket.{ protocol as P, * }
import lila.room.RoomSocket.{ Protocol as RP, * }

import java.util.UUID

final class RoundSocket(
    socketKit: ParallelSocketKit,
    putUserLag: userLag.Put,
    roundDependencies: RoundAsyncActor.Dependencies,
    proxyDependencies: GameProxy.Dependencies,
    scheduleExpiration: ScheduleExpiration,
    messenger: Messenger,
    goneWeightsFor: Game => Fu[(Float, Float)],
    mobileSocket: RoundMobile,
    shutdown: CoordinatedShutdown
)(using Executor)(using scheduler: Scheduler):

  import RoundSocket.*

  private var stopping = false
  private var pendingCaesarEvent: Option[String] = None

  Lilakka.shutdown(shutdown, _.PhaseServiceUnbind, "Stop round socket"): () =>
    stopping = true
    rounds
      .tellAllWithAck(RoundAsyncActor.LilaStop.apply)
      .map: nb =>
        Lilakka.shutdownLogger.info(s"$nb round asyncActors have stopped")

  def getGame(gameId: GameId): Fu[Option[Game]] =
    rounds
      .getOrMake(gameId)
      .getGame
      .addEffect: g =>
        if g.isEmpty then finishRound(gameId)

  def getGames(gameIds: List[GameId]): Fu[List[(GameId, Option[Game])]] =
    gameIds.parallel: id =>
      rounds.getOrMake(id).getGame.dmap { id -> _ }

  def getMany(gameIds: List[GameId]): Fu[List[GameAndSocketStatus]] =
    gameIds
      .sequentially: id =>
        gameAndStatusIfPresent(id).orElse:
          roundDependencies.gameRepo
            .game(id)
            .map2: g =>
              GameAndSocketStatus(g, SocketStatus.default)
      .map(_.flatten)

  def gameIfPresent(gameId: GameId): Fu[Option[Game]] = rounds.getIfPresent(gameId).so(_.getGame)

  // get the proxied version of the game
  def upgradeIfPresent(game: Game): Fu[Game] =
    rounds.getIfPresent(game.id).fold(fuccess(game))(_.getGame.dmap(_ | game))

  // update the proxied game
  def updateIfPresent(gameId: GameId)(f: Game => Game): Funit =
    rounds.getIfPresent(gameId).so(_.updateGame(f))

  def gameAndStatusIfPresent(gameId: GameId): Fu[Option[GameAndSocketStatus]] =
    rounds.askIfPresent[GameAndSocketStatus](gameId)(GetGameAndSocketStatus.apply)

  def flushIfPresent(gameId: GameId): Funit =
    rounds.getIfPresent(gameId).so(_.flushGame())

  val rounds = AsyncActorConcMap[GameId, RoundAsyncActor](
    mkAsyncActor = id =>
      makeRoundActor(id, SocketVersion(0), roundDependencies.gameRepo.game(id).recoverDefault(none[Game])),
    initialCapacity = 65_536
  )

  private def makeRoundActor(id: GameId, version: SocketVersion, gameFu: Fu[Option[Game]]) =
    given proxy: GameProxy = GameProxy(id, proxyDependencies, gameFu)
    val roundActor = RoundAsyncActor(
      dependencies = roundDependencies,
      gameId = id,
      socketSend = sendForGameId(id),
      putUserLag,
      version = version
    )
    terminationDelay.schedule(id)
    gameFu.dforeach:
      _.foreach: game =>
        scheduleExpiration.exec(game)
        goneWeightsFor(game).dforeach: w =>
          roundActor ! RoundAsyncActor.SetGameInfo(game, w)
    roundActor

  private val roundHandler: SocketHandler =
    case Protocol.In.PlayerMove(fullId, uci, blur, lag) if !stopping =>
      rounds.tell(fullId.gameId, HumanPlay(fullId.playerId, uci, blur, lag, none))
    case Protocol.In.PlayerDo(fullId, tpe) if !stopping =>
      def forward(f: GamePlayerId => Any) = rounds.tell(fullId.gameId, f(fullId.playerId))
      tpe match
        case "moretime"      => forward(Moretime(_))
        case "rematch-yes"   => forward(RoundBus.Rematch(_, true))
        case "rematch-no"    => forward(RoundBus.Rematch(_, false))
        case "takeback-yes"  => forward(RoundBus.Takeback(_, true))
        case "takeback-no"   => forward(RoundBus.Takeback(_, false))
        case "draw-yes"      => forward(RoundBus.Draw(_, true))
        case "draw-no"       => forward(RoundBus.Draw(_, false))
        case "draw-claim"    => forward(DrawClaim(_))
        case "resign"        => forward(RoundBus.Resign(_))
        case "resign-force"  => forward(RoundBus.ResignForce(_))
        case "blindfold-yes" => forward(Blindfold(_, true))
        case "blindfold-no"  => forward(Blindfold(_, false))
        case "draw-force"    => forward(DrawForce(_))
        case "abort"         => forward(RoundBus.Abort(_))
        case "outoftime"     => forward(_ => RoundBus.QuietFlag) // mobile app BC
        case t               => logger.warn(s"Unhandled round socket message: $t")
    case Protocol.In.Flag(gameId, color, fromPlayerId) => rounds.tell(gameId, ClientFlag(color, fromPlayerId))
    case Protocol.In.PlayerChatSay(id, Right(color), msg) =>
      gameIfPresent(id).foreach:
        _.foreach:
          messenger.owner(_, color, msg)
    case Protocol.In.PlayerChatSay(id, Left(userId), msg) =>
      messenger.owner(id, userId, msg)
    case Protocol.In.WatcherChatSay(id, userId, msg) =>
      messenger.watcher(id, userId, msg)
    case RP.In.ChatTimeout(roomId, modId, suspect, reason, text) =>
      messenger.timeout(ChatId(s"$roomId/w"), suspect, reason, text)(using modId)
    case Protocol.In.Berserk(gameId, userId) => Bus.pub(Berserk(gameId, userId))
    case Protocol.In.PlayerOnlines(onlines) =>
      onlines.foreach:
        case (gameId, Some(on)) =>
          rounds.tell(gameId, on)
          terminationDelay.cancel(gameId)
        case (gameId, _) =>
          if rounds.exists(gameId) then terminationDelay.schedule(gameId)
    case Protocol.In.Bye(fullId) => rounds.tell(fullId.gameId, ByePlayer(fullId.playerId))
    case RP.In.TellRoomSri(_, P.In.TellSri(_, _, tpe, _)) =>
      logger.warn(s"Unhandled round socket message: $tpe")
    case hold: Protocol.In.HoldAlert => rounds.tell(hold.fullId.gameId, hold)
    case r: Protocol.In.SelfReport   => Bus.pub(r)
    case RP.In.SetVersions(versions) =>
      preloadRoundsWithVersions(versions)
      send(Protocol.Out.versioningReady)
    case P.In.Ping(id) => send(P.Out.pong(id))
    case Protocol.In.GetGame(reqId, anyId) =>
      val gameId = anyId match {
        case Left(fullId) => fullId.gameId
        case Right(id)    => id
      }
      for
        game <- rounds.ask[GameAndSocketStatus](gameId)(GetGameAndSocketStatus.apply)
        data <- mobileSocket.online(game.game, gameId, game.socket)
      yield sendForGameId(gameId).exec(Protocol.Out.respond(reqId, data))

    case Protocol.In.WsLatency(millis) => MoveLatMonitor.wsLatency.set(millis)
    // Caesar variant message handlers  
    case Protocol.In.CaesarTokenUsed(gameId, color, index) =>
      rounds.tell(gameId, CaesarTokenUsed(gameId, color, index))
    case Protocol.In.CaesarPlayerInitiatedSwitch(gameId, color) =>
      rounds.tell(gameId, CaesarPlayerInitiatedSwitch(gameId, color))
    case Protocol.In.CaesarTimerSync(gameId) =>
      rounds.tell(gameId, CaesarTimerSync(gameId))
    // REMOVED: CaesarKeepalive handling - was causing disconnection issues
    // case Protocol.In.CaesarKeepalive(gameId, countdown) =>
    //   logger.debug(s"[Caesar] Keepalive received for game $gameId (countdown: $countdown)")
    case Protocol.In.CaesarCountdownExpired(gameId, pieceColor) =>
      rounds.tell(gameId, CaesarCountdownExpired(gameId, pieceColor))
    case Protocol.In.CaesarEventReady(gameId, traceId) =>
      rounds.tell(gameId, Protocol.In.CaesarEventReady(gameId, traceId))
    case Protocol.In.CaesarTokenDecision(gameId, traceId, tokenUsed) =>
      rounds.tell(gameId, Protocol.In.CaesarTokenDecision(gameId, traceId, tokenUsed))
    case P.In.WsBoot =>
      logger.warn("Remote socket boot")
      // schedule termination for all game asyncActors
      // until players actually reconnect
      rounds.foreachKey(terminationDelay.schedule)
      rounds.tellAll(RoundAsyncActor.WsBoot)
    case Protocol.In.CaesarEventCompleted(gameId: GameId, eventId: String) =>
      rounds.tell(gameId, Protocol.In.CaesarEventCompleted(gameId, eventId))

  private def finishRound(gameId: GameId): Unit =
    rounds.terminate(gameId, _ ! RoundAsyncActor.Stop)

  private val send: ParallelSocketSend = socketKit.send("r-out", 16)

  private val sendForGameId: GameId => SocketSend = gameId =>
    SocketSend(msg => send.sticky(gameId.value, msg))

  socketKit
    .subscribe("r-in", Protocol.In.reader.orElse(RP.In.reader), 16)(
      roundHandler.orElse(socketKit.baseHandler)
    )
    .andDo(send(P.Out.boot))

  Bus.sub[TvSelect]:
    case TvSelect(gameId, speed, _, json) =>
      sendForGameId(gameId).exec(Protocol.Out.tvSelect(gameId, speed, json))

  Bus.sub[Tell]:
    case Tell(gameId, e @ RoundBus.BotConnected(color, v)) =>
      rounds.tell(gameId, e)
      sendForGameId(gameId).exec(Protocol.Out.botConnected(gameId, color, v))
    case Tell(gameId, msg) => rounds.tell(gameId, msg)

  Bus.sub[lila.tree.AnalysisProgress]: progress =>
    rounds.tellIfPresent(progress.gameId, progress)

  Bus.sub[lila.game.actorApi.NotifyRematch]: rematch =>
    rounds.tellIfPresent(rematch.rematchOf, rematch)

  Bus.sub[FishnetStart.type](rounds.tellAll(_))
  Bus.sub[TellMany]:
    case TellMany(gameIds, msg) => rounds.tellIds(gameIds, msg)
  Bus.sub[SocketExists]:
    case SocketExists(gameId, promise) => promise.success(rounds.exists(gameId))

  Bus.sub[TourStanding]:
    case TourStanding(tourId, json) => send(Protocol.Out.tourStanding(tourId, json))

  Bus.sub[lila.core.game.StartGame]:
    case lila.core.game.StartGame(game) if game.hasClock =>
      game.userIds.some
        .filter(_.nonEmpty)
        .foreach: usersPlaying =>
          sendForGameId(game.id).exec(Protocol.Out.startGame(usersPlaying))

  Bus.sub[lila.core.game.FinishGame]:
    case lila.core.game.FinishGame(game, _) if game.hasClock =>
      game.userIds.some
        .filter(_.nonEmpty)
        .foreach: usersPlaying =>
          sendForGameId(game.id).exec(Protocol.Out.finishGame(game.id, game.winnerColor, usersPlaying))

  Bus.sub[lila.core.round.DeleteUnplayed]:
    case lila.core.round.DeleteUnplayed(gameId) => finishRound(gameId)

  Bus.subscribeFunDyn(BusChan.round.chan, BusChan.global.chan):
    case lila.core.chat.ChatLine(id, l, json) =>
      val line = lila.chat.RoundLine(l, json, id.value.endsWith("/w"))
      rounds.tellIfPresent(GameId.take(id.value), line)
    case lila.core.chat.OnTimeout(id, userId) if id.value.endsWith("/w") =>
      send:
        RP.Out.tellRoom(GameId.take(id.value).into(RoomId), makeMessage("chat_timeout", userId))
    case lila.core.chat.OnReinstate(id, userId) if id.value.endsWith("/w") =>
      send:
        RP.Out.tellRoom(GameId.take(id.value).into(RoomId), makeMessage("chat_reinstate", userId))

  scheduler.scheduleWithFixedDelay(25.seconds, tickInterval): () =>
    rounds.tellAll(RoundAsyncActor.Tick)

  scheduler.scheduleWithFixedDelay(60.seconds, 60.seconds): () =>
    lila.mon.round.asyncActorCount.update(rounds.size)

  private val terminationDelay = TerminationDelay(scheduler, 1.minute, finishRound)

  // on startup we get all ongoing game IDs and versions from lila-ws
  // load them into round actors with batched DB queries
  private def preloadRoundsWithVersions(rooms: Iterable[(String, SocketVersion)]) =
    val bootLog = lila.log("boot")

    // load all actors synchronously, giving them game futures from promises we'll fulfill later
    val gamePromises: Map[GameId, Promise[Option[Game]]] = rooms.view.map { (id, version) =>
      val promise = Promise[Option[Game]]()
      val gameId  = GameId(id)
      rounds.loadOrTell(
        gameId,
        load = () => makeRoundActor(gameId, version, promise.future),
        tell = _ ! SetVersion(version)
      )
      gameId -> promise
    }.toMap

    // fulfill the promises with batched DB requests
    rooms
      .map(_._1)
      .grouped(1024)
      .map: ids =>
        roundDependencies.gameRepo
          .byIdsCursor(GameId.from(ids))
          .foldWhile(Set.empty[GameId])(
            (ids, game) =>
              Cursor.Cont[Set[GameId]]:
                gamePromises.get(game.id).foreach(_.success(game.some))
                ids + game.id
            ,
            Cursor.ContOnError { (_, err) => bootLog.error("Can't load round game", err) }
          )
          .recover { case e: Exception =>
            bootLog.error(s"RoundSocket Can't load ${ids.size} round games", e)
            Set.empty
          }
          .chronometer
          .log(bootLog)(loadedIds => s"RoundSocket Loaded ${loadedIds.size}/${ids.size} round games")
          .result
      .parallel
      .map(_.flatten.toSet)
      .andThen:
        case scala.util.Success(loadedIds) =>
          val missingIds = gamePromises.keySet -- loadedIds
          if missingIds.nonEmpty then
            bootLog.warn:
              s"RoundSocket ${missingIds.size} round games could not be loaded: ${missingIds.take(20).mkString(" ")}"
            missingIds.foreach: id =>
              gamePromises.get(id).foreach(_.success(none))
        case scala.util.Failure(err) =>
          bootLog.error(s"RoundSocket Can't load ${gamePromises.size} round games", err)
      .chronometer
      .log(bootLog)(ids => s"RoundSocket Done loading ${ids.size}/${gamePromises.size} round games")

object RoundSocket:

  val tickSeconds       = 5
  val tickInterval      = tickSeconds.seconds
  val ragequitTimeout   = 10.seconds
  val disconnectTimeout = 40.seconds

  def povDisconnectTimeout(pov: Pov): FiniteDuration =
    if !pov.game.hasClock
    then 30.days
    else
      disconnectTimeout * {
        pov.game.speed match
          case Speed.Classical => 3
          case Speed.Rapid     => 2
          case _               => 1
      } / {
        import chess.variant.*
        (pov.game.chess.position.materialImbalance, pov.game.variant) match
          case (_, Antichess | Crazyhouse | Horde)                                   => 1
          case (i, _) if (pov.color.white && i <= -4) || (pov.color.black && i >= 4) => 3
          case _                                                                     => 1
      } / {
        if pov.player.hasUser then 1 else 2
      }

  object Protocol:

    object In:

      case class PlayerOnlines(onlines: Iterable[(GameId, Option[RoomCrowd])])                    extends P.In
      case class PlayerDo(fullId: GameFullId, tpe: String)                                        extends P.In
      case class PlayerMove(fullId: GameFullId, uci: Uci, blur: Boolean, lag: MoveMetrics)        extends P.In
      case class PlayerChatSay(gameId: GameId, userIdOrColor: Either[UserId, Color], msg: String) extends P.In
      case class WatcherChatSay(gameId: GameId, userId: UserId, msg: String)                      extends P.In
      case class Bye(fullId: GameFullId)                                                          extends P.In
      case class HoldAlert(fullId: GameFullId, ip: IpAddress, mean: Int, sd: Int)                 extends P.In
      case class Flag(gameId: GameId, color: Color, fromPlayerId: Option[GamePlayerId])           extends P.In
      case class Berserk(gameId: GameId, userId: UserId)                                          extends P.In
      case class SelfReport(fullId: GameFullId, ip: IpAddress, userId: Option[UserId], name: String)
          extends P.In
      case class GetGame(reqId: Int, anyId: Either[GameFullId, GameId])                           extends P.In
      case class WsLatency(millis: Int)                                                           extends P.In
      // Caesar variant
      case class CaesarTokenUsed(gameId: GameId, color: Color, index: Int)                                    extends P.In
      case class CaesarPlayerInitiatedSwitch(gameId: GameId, color: Color)                        extends P.In
      case class CaesarTimerSync(gameId: GameId)                                                  extends P.In
      case class CaesarCountdownExpired(gameId: GameId, pieceColor: Color)                        extends P.In
      case class CaesarEventReady(gameId: GameId, traceId: String)                                 extends P.In
      case class CaesarTokenDecision(gameId: GameId, traceId: String, tokenUsed: Boolean)            extends P.In
      case class CaesarEventCompleted(gameId: GameId, eventId: String) extends P.In
      case class PreCaesarState(gameId: GameId, freezeTime: String, players: String, switchColor: Color, message: String) extends P.In
      // REMOVED: CaesarKeepalive - was causing disconnection issues
      // case class CaesarKeepalive(gameId: GameId, countdown: Int) extends P.In

      val reader: P.In.Reader =
        case msg @ P.RawMsg(msgType, raw) =>
          logger.info(s"[DEBUG][RoundSocket] Reader received: msgType='$msgType', args=${raw.args.mkString("[", ",", "]")}")
        
        msgType match {
          case "r/ons" =>
            PlayerOnlines:
              P.In
                .commas(raw.args)
                .map:
                  _.splitAt(GameId.size) match
                    case (gameId, cs) =>
                      (
                        GameId(gameId),
                        cs.nonEmpty.option(RoomCrowd(cs(0) == '+', cs(1) == '+'))
                      )
            .some
            
          case "r/do" =>
            raw.get(2) { case Array(fullId, payload) =>
              for
                obj <- Json.parse(payload).asOpt[JsObject]
                tpe <- obj.str("t")
              yield PlayerDo(GameFullId(fullId), tpe)
            }
            
          case "r/move" =>
            raw.get(6) { case Array(fullId, uciS, blurS, lagS, mtS, fraS) =>
              Uci(uciS).map: uci =>
                PlayerMove(
                  GameFullId(fullId),
                  uci,
                  P.In.boolean(blurS),
                  MoveMetrics(centis(lagS), centis(mtS), centis(fraS))
                )
            }
            
          case "chat/say" =>
            raw.get(3) { case Array(roomId, author, msg) =>
              PlayerChatSay(GameId(roomId), readColor(author).toRight(UserId(author)), msg).some
            }
            
          case "chat/say/w" =>
            raw.get(3) { case Array(roomId, userId, msg) =>
              WatcherChatSay(GameId(roomId), UserId(userId), msg).some
            }
            
          case "r/berserk" =>
            raw.get(2) { case Array(gameId, userId) =>
              Berserk(GameId(gameId), UserId(userId)).some
            }
            
          case "r/bye" => 
            Bye(GameFullId(raw.args)).some
            
          case "r/hold" =>
            raw.get(4) { case Array(fullId, ip, meanS, sdS) =>
              for
                mean <- meanS.toIntOption
                sd   <- sdS.toIntOption
                ip   <- IpAddress.from(ip)
              yield HoldAlert(GameFullId(fullId), ip, mean, sd)
            }
            
          case "r/report" =>
            raw.get(4) { case Array(fullId, ip, user, name) =>
              IpAddress.from(ip).map { ip =>
                SelfReport(GameFullId(fullId), ip, UserId.from(P.In.optional(user)), name)
              }
            }
            
          case "r/flag" =>
            raw.get(3) { case Array(gameId, color, playerId) =>
              readColor(color).map:
                Flag(GameId(gameId), _, P.In.optional(playerId).map { GamePlayerId(_) })
            }
            
          case "r/get" =>
            raw.get(2) { case Array(reqId, anyId) =>
              reqId.toIntOption.map: req =>
                if anyId.length > 8 then GetGame(req, Left(GameFullId(anyId)))
                else GetGame(req, Right(GameId(anyId)))
            }
            
          case "r/latency" => 
            raw.args.toIntOption.map(WsLatency.apply)
            
          // Caesar variant messages
          case "r/caesar-token-decision" =>
            raw.get(3) { case Array(gameId, traceId, tokenUsedStr) =>
              Some(CaesarTokenDecision(GameId(gameId), traceId, tokenUsedStr.toBoolean))
            }
            
          case "r/caesar-token" =>
            logger.info(s"[DEBUG][RoundSocket] Received r/caesar-token: raw=${raw.args.mkString(",")}")
            raw.get(3) { case Array(gameId, colorStr, indexStr) =>
              (for {
                color <- readColor(colorStr)
                index <- indexStr.toIntOption
              } yield CaesarTokenUsed(GameId(gameId), color, index)).orElse {
                logger.warn(s"[Caesar] Invalid caesar-token args: gameId=$gameId, colorStr=$colorStr, indexStr=$indexStr")
                None
              }
            }
            
          case "r/caesar-player-switch" =>
            raw.get(2) { case Array(gameId, colorStr) =>
              readColor(colorStr).map: color =>
                CaesarPlayerInitiatedSwitch(GameId(gameId), color)
            }
            
          case "r/caesar-timer-sync" =>
            raw.get(1) { case Array(gameId) =>
              Some(CaesarTimerSync(GameId(gameId)))
            }
            
          case "r/caesar-countdown-expired" =>
            raw.get(2) { case Array(gameId, colorStr) =>
              readColor(colorStr).map: color =>
                CaesarCountdownExpired(GameId(gameId), color)
            }
            
          case "r/caesar-event-completed" =>
            raw.get(2) { case Array(gameId, eventId) =>
              Some(CaesarEventCompleted(GameId(gameId), eventId))
            }
            
          case "r/caesar-event-ready" =>
            raw.get(2) { case Array(gameId, traceId) =>
              Some(CaesarEventReady(GameId(gameId), traceId))
            }
            
          // Unhandled message types
          case _ =>
            logger.info(s"[DEBUG][RoundSocket] Unhandled message type: $msgType")
            None
          }
      
        // REMOVED: r/caesar-keepalive - was causing disconnection issues
        // case P.RawMsg("r/caesar-keepalive", raw) =>
        //   raw.get(2) { case Array(gameId, countdownS) =>
        //     for
        //       countdown <- countdownS.toIntOption
        //     yield CaesarKeepalive(GameId(gameId), countdown)
        //   }

      private def centis(s: String): Option[Centis] =
        if s == "-" then none
        else Centis.from(s.toIntOption)

      private def readColor(s: String) =
        if s == "w" then Some(White)
        else if s == "b" then Some(Black)
        else None

    object Out:
      import lila.core.socket.makeMessage

      def resyncPlayer(fullId: GameFullId)        = s"r/resync/player $fullId"
      def gone(fullId: GameFullId, gone: Boolean) = s"r/gone $fullId ${P.Out.boolean(gone)}"
      def goneIn(fullId: GameFullId, millis: Long) =
        val seconds = Math.ceil(millis / 1000d / tickSeconds).toInt * tickSeconds
        s"r/goneIn $fullId $seconds"

      def tellVersion(roomId: RoomId, version: SocketVersion, e: lila.core.game.Event) =
        val flags = StringBuilder(2)
        if e.watcher then flags += 's'
        else if e.owner then flags += 'p'
        else
          e.only
            .map(_.fold('w', 'b'))
            .orElse:
              e.moveBy.map(_.fold('W', 'B'))
            .foreach(flags.+=)
        if e.troll then flags += 't'
        if flags.isEmpty then flags += '-'
        s"r/ver $roomId $version $flags ${e.typ} ${e.data}"

      def tvSelect(gameId: GameId, speed: chess.Speed, data: JsObject) =
        s"tv/select $gameId ${speed.id} ${Json.stringify(data)}"

      def botConnected(gameId: GameId, color: Color, v: Boolean) =
        s"r/bot/online $gameId ${P.Out.color(color)} ${P.Out.boolean(v)}"

      def tourStanding(tourId: TourId, data: JsValue) =
        s"r/tour/standing $tourId ${Json.stringify(data)}"

      def startGame(users: List[UserId]) = s"r/start ${P.Out.commas(users)}"
      def finishGame(gameId: GameId, winner: Option[Color], users: List[UserId]) =
        s"r/finish $gameId ${P.Out.color(winner)} ${P.Out.commas(users)}"

      def respond(reqId: Int, data: JsObject) = s"req/response $reqId ${Json.stringify(data)}"

      def versioningReady = "r/versioning-ready"

      // Caesar variant methods
      def caesarUpdateTokens(gameId: String, white: Int, black: Int) =
        s"caesar/update-tokens $gameId $white $black"
      def caesarStartSwitch(gameId: String, squares: List[String], color: String, countdown: Int, switchSubType: String) =
        s"caesar/start-switch $gameId ${squares.mkString(",")} $color $countdown $switchSubType"
      def caesarTimerSync(gameId: String, countdown: Int, pieceColor: Color, square: chess.Square) =
        s"caesar/timer-sync $gameId $countdown ${pieceColor.name} ${square}"
      def caesarSwitchBlocked(gameId: String, square: String, color: String) =
        s"caesar/switch-blocked $gameId $square $color"
      def caesarNoSwitchAvailable(gameId: String, message: String) =
        s"caesar/no-switch-available $gameId $message"
      def caesarEventStart(gameId: GameId, data: JsObject) =
        Json.stringify(makeMessage("caesar_event_start", data.deepMerge(Json.obj("gameId" -> gameId.value))))
      def caesarEventCountdown(gameId: GameId, data: JsObject) =
        Json.stringify(makeMessage("caesar_event_countdown", data.deepMerge(Json.obj("gameId" -> gameId.value))))

  final private class TerminationDelay(
      scheduler: Scheduler,
      duration: FiniteDuration,
      terminate: GameId => Unit
  )(using Executor):

    private val terminations = scalalib.ConcurrentMap[GameId, Cancellable](65536)

    def schedule(gameId: GameId): Unit =
      terminations.compute(gameId): canc =>
        canc.foreach(_.cancel())
        scheduler
          .scheduleOnce(duration):
            terminations.remove(gameId)
            terminate(gameId)
          .some

    def cancel(gameId: GameId): Unit =
      terminations.remove(gameId).foreach(_.cancel())
