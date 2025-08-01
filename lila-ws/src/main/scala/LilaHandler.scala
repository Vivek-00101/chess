package lila.ws
import cats.data.NonEmptyList
import chess.{ Color, Square }
import com.typesafe.scalalogging.Logger
import org.apache.pekko.actor.typed.{ ActorRef, Scheduler }
import scalalib.ThreadLocalRandom

import lila.ws.util.Batcher

import ipc.*

final class LilaHandler(
    lila: Lila,
    users: Users,
    friendList: FriendList,
    roomCrowd: RoomCrowd,
    roundCrowd: RoundCrowd,
    mongo: Mongo,
    clients: ActorRef[Clients.Control],
    services: Services
)(using Executor, Scheduler):

  import LilaOut.*
  import Bus.publish

  private val logger = Logger(getClass)

  private val siteHandler: Emit[LilaOut] =

    case Mlat(millis)            => publish(_.mlat, ClientIn.Mlat(millis))
    case TellFlag(flag, payload) => publish(_.flag(flag), ClientIn.Payload(payload))
    case TellSri(sri, payload)   => publish(_.sri(sri), ClientIn.Payload(payload))
    case TellSris(sris, payload) => sris.foreach { sri => publish(_.sri(sri), ClientIn.Payload(payload)) }
    case TellAll(payload)        => publish(_.all, ClientIn.Payload(payload))

    case TellUsers(us, json)  => users.tellMany(us, ClientIn.Payload(json))
    case DisconnectUser(user) => users.kick(user)
    case TellRoomUser(roomId, user, json) =>
      users.tellOne(user, ClientIn.onlyFor(_.Room(roomId), ClientIn.Payload(json)))
    case TellRoomUsers(roomId, us, json) =>
      users.tellMany(us, ClientIn.onlyFor(_.Room(roomId), ClientIn.Payload(json)))
    case SetTroll(user, v) =>
      users.setTroll(user, v)
      mongo.troll.set(user, v)

    case Follow(left, right)   => friendList.follow(left, right)
    case UnFollow(left, right) => friendList.unFollow(left, right)

    case ApiUserOnline(user, true) =>
      clients ! Clients.Control.Start(
        ApiActor.start(ApiActor.Deps(user, services)),
        Promise[_root_.lila.ws.Client]()
      )
    case ApiUserOnline(user, false) => users.tellOne(user, ClientCtrl.ApiDisconnect)

    case Impersonate(user, by)      => Impersonations(user, by)
    case StreamersOnline(streamers) => Streamer.set(streamers)
    case Pong(pingAt)               => Monitor.ping.record("site", pingAt)

    case LilaStop(reqId) =>
      logger.info("******************** LILA STOP ********************")
      lila.emit.site(LilaIn.ReqResponse(reqId, "See you on the other side"))
      lila.currentStatus.setOffline()
      publish(_.roundPlayer, ClientIn.ServerRestart)

    case msg => logger.warn(s"Unhandled site: $msg")

  private val lobbyHandler: Emit[LilaOut] =

    case TellLobbyUsers(us, json) =>
      users.tellMany(us, ClientIn.onlyFor(_.Lobby, ClientIn.Payload(json)))

    case TellLobby(payload)       => publish(_.lobby, ClientIn.Payload(payload))
    case TellLobbyActive(payload) => publish(_.lobby, ClientIn.LobbyNonIdle(ClientIn.Payload(payload)))
    case TellSris(sris, payload)  => sris.foreach { sri => publish(_.sri(sri), ClientIn.Payload(payload)) }
    case LobbyPairings(pairings) =>
      pairings.foreach { (sri, fullId) => publish(_.sri(sri), ClientIn.LobbyPairing(fullId)) }

    case site: SiteOut => siteHandler(site)
    case msg           => logger.warn(s"Unhandled lobby: $msg")

  private val simulHandler: Emit[LilaOut] =
    case LilaOut.RoomFilterPresent(reqId, roomId, userIds) =>
      lila.emit.simul(LilaIn.ReqResponse(reqId, roomCrowd.filterPresent(roomId, userIds).mkString(",")))
    case LilaBoot => roomBoot(_.idFilter.simul, lila.emit.simul)
    case msg      => roomHandler(msg)

  private val teamHandler: Emit[LilaOut] =
    case LilaBoot => roomBoot(_.idFilter.team, lila.emit.team)
    case msg      => roomHandler(msg)

  private val swissHandler: Emit[LilaOut] =
    case LilaBoot => roomBoot(_.idFilter.swiss, lila.emit.swiss)
    case msg      => roomHandler(msg)

  private val tourHandler: Emit[LilaOut] =
    case GetWaitingUsers(roomId, name) =>
      mongo
        .tournamentActiveUsers(roomId.into(Tour.Id))
        .zip(mongo.tournamentPlayingUsers(roomId.into(Tour.Id)))
        .foreach: (active, playing) =>
          val present   = roomCrowd.getUsers(roomId)
          val standby   = active.diff(playing)
          val allAbsent = standby.diff(present)
          lila.emit.tour(LilaIn.WaitingUsers(roomId, present.intersect(standby)))
          val absent =
            if allAbsent.sizeIs > 100
            then ThreadLocalRandom.shuffle(allAbsent).take(80)
            else allAbsent
          if absent.nonEmpty then users.tellMany(absent, ClientIn.TourReminder(roomId.into(Tour.Id), name))
    case LilaBoot => roomBoot(_.idFilter.tour, lila.emit.tour)
    case msg      => roomHandler(msg)

  private val studyHandler: Emit[LilaOut] =

    val batcher = Batcher[RoomId, ClientIn.Versioned, NonEmptyList[ClientIn.Versioned]](
      maxBatchSize = 100,
      initialCapacity = 64,
      timeout = 100.millis,
      append = (prev, elem) => prev.fold(NonEmptyList.one(elem))(_.prepend(elem)),
      emit = (roomId, batch) => tellRoomVersionBatch(roomId, batch)
    )

    _ match
      case t: TellRoomVersion => batcher.add(t.roomId, ClientIn.Versioned(t.json, t.version, t.troll))
      case TellRoomChat(roomId, version, troll, payload) =>
        batcher.add(roomId, ClientIn.Versioned(payload, version, troll))
      case LilaOut.RoomIsPresent(reqId, roomId, userId) =>
        lila.emit.study(LilaIn.ReqResponse(reqId, roomCrowd.isPresent(roomId, userId).toString))
      case LilaBoot => roomBoot(_.idFilter.study, lila.emit.study)
      case lilaOut  => roomHandler(lilaOut)

  import scala.language.implicitConversions
  private given Conversion[Game.Id, RoomId] with
    def apply(id: Game.Id): RoomId = id.into(RoomId)

  private val roundHandler: Emit[LilaOut] = 
    case RoundVersion(gameId, version, flags, tpe, data) =>
      val versioned = ClientIn.RoundVersioned(version, flags, tpe, data)
      History.round.add(gameId, versioned)
      publish(_.room(gameId), versioned)
      if tpe == "move" || tpe == "drop" then Fens.move(gameId, data, flags.moveBy)
      else if tpe == "boardUpdate" then
        logger.info(s"[CAESAR] *** boardUpdate event received in lila-ws for game $gameId ***")
        logger.info(s"[CAESAR] boardUpdate data: ${data.value}")
        // Handle boardUpdate events (like Caesar piece color changes)
        logger.info(s"[CAESAR] Processing boardUpdate event for game $gameId")
        // IMPORTANT: The frontend boardUpdate handler will handle this event
        // No need to create additional FEN messages here
        logger.info(s"[CAESAR] Forwarding boardUpdate to frontend for processing")
      else
        logger.info(s"[CAESAR] Received event type: $tpe for game $gameId (not boardUpdate)")
    case TellRoom(roomId, payload) => publish(_.room(roomId), ClientIn.Payload(payload))
    case RoundResyncPlayer(fullId) =>
      publish(_.room(fullId.gameId), ClientIn.RoundResyncPlayer(fullId.playerId))
    case RoundGone(fullId, gone) =>
      publish(_.room(fullId.gameId), ClientIn.RoundGone(fullId.playerId, gone))
    case RoundGoneIn(fullId, seconds) =>
      publish(_.room(fullId.gameId), ClientIn.RoundGoneIn(fullId.playerId, seconds))
    case RoundTourStanding(tourId, data) =>
      publish(_.tourStanding(tourId), ClientIn.roundTourStanding(data))
    case LilaOut.CaesarStartSwitch(gameId, squares, color, countdown, switchSubType) =>
      val msg = CaesarHandler.StartSwitch(Game.Id(gameId), squares.map(Square.fromKey).flatten.toList, Color.fromName(color).getOrElse(Color.White), countdown, switchSubType)
      val clientMsg = CaesarClientIn.SwitchHighlight(Game.Id(gameId), msg.squares, msg.color, msg.countdown, switchSubType).toClientIn
      publish(_.room(Game.Id(gameId)), clientMsg)
    case LilaOut.CaesarUpdateTokens(gameId, white, black) =>
      val clientMsg = CaesarClientIn.TokensAvailable(Game.Id(gameId), white, black, Some(List(0, 0, 0)), Some(List(0, 0, 0))).toClientIn
      logger.info(s"[CAESAR] *** LilaHandler.CaesarUpdateTokens ***")
      logger.info(s"[CAESAR] LilaHandler.CaesarUpdateTokens: $clientMsg")
      publish(_.room(Game.Id(gameId)), clientMsg)
    case LilaOut.CaesarPieceSwitched(gameId, square, color) =>
      Square.fromKey(square).foreach { sq =>
        Color.fromName(color).foreach { col =>
          val clientMsg = CaesarClientIn.PieceSwitched(Game.Id(gameId), sq, col).toClientIn
          publish(_.room(Game.Id(gameId)), clientMsg)
        }
      }
    case LilaOut.CaesarTimerSync(gameId, countdown, pieceColor) =>
      val colorOpt = pieceColor.flatMap(Color.fromName)
      val clientMsg = CaesarClientIn.TimerSync(Game.Id(gameId), countdown, colorOpt).toClientIn
      publish(_.room(Game.Id(gameId)), clientMsg)
    case LilaOut.CaesarSwitchBlocked(gameId, square, color) =>
      Square.fromKey(square).foreach { sq =>
        Color.fromName(color).foreach { col =>
          val clientMsg = CaesarClientIn.SwitchBlocked(Game.Id(gameId), sq, col).toClientIn
          publish(_.room(Game.Id(gameId)), clientMsg)
        }
      }
    case LilaOut.CaesarNoSwitchAvailable(gameId, message) =>
      val clientMsg = CaesarClientIn.NoSwitchAvailable(Game.Id(gameId), message).toClientIn
      publish(_.room(Game.Id(gameId)), clientMsg)
    case LilaOut.CaesarTokensUpdate(json) =>
      // Parse the JSON and forward as a caesarTokens message to the frontend
      try
        import play.api.libs.json._
        val jsonObj = Json.parse(json.value).as[JsObject]
        val clientMsg = ClientIn.Payload(JsonString(Json.stringify(jsonObj)))
        publish(_.room(Game.Id(jsonObj.value("gameId").as[String])), clientMsg)
      catch
        case e: Exception =>
          logger.error(s"[Caesar] Failed to parse CaesarTokensUpdate: ${e.getMessage}")
    case LilaOut.CaesarTokenUpdate(gameId, whiteTokens, blackTokens, whiteTokenClickedOrder, blackTokenClickedOrder) =>
      // Forward the caesarTokenUpdate message to the frontend
      val clientMsg = CaesarClientIn.TokensAvailable(Game.Id(gameId), whiteTokens, blackTokens, Some(whiteTokenClickedOrder.toList), Some(blackTokenClickedOrder.toList)).toClientIn
      publish(_.room(Game.Id(gameId)), clientMsg)
    case o: TvSelect => Tv.select(o)
    case o @ RoomStop(roomId) =>
      History.round.stop(Game.Id(roomId.value))
      publish(_.room(roomId), ClientCtrl.Disconnect(o.toString))
    case RoundBotOnline(gameId, color, v) => roundCrowd.botOnline(gameId, color, v)
    case GameStart(users) =>
      users.foreach: u =>
        friendList.startPlaying(u)
        publish(_.userTv(u.into(UserTv)), ClientIn.Resync)
    case GameFinish(gameId, winner, users) =>
      users.foreach(friendList.stopPlaying)
      Fens.finish(gameId, winner)
    case LilaResponse(reqId, body) => LilaRequest.onResponse(reqId, body)
    case Pong(pingAt) =>
      val millis = Monitor.ping.record("round", pingAt)
      lila.emit.round(LilaIn.RoundLatency(millis))
    case LilaBoot =>
      logger.info("#################### LILA BOOT ####################")
      lila.emit.round(LilaIn.RoomSetVersions(History.round.allVersions))
    case VersioningReady =>
      logger.info("#################### LILA VERSIONING READY ####################")
      lila.currentStatus.setOnline()
      Impersonations.reset()
    case msg => roomHandler(msg)

  private val racerHandler: Emit[LilaOut] =
    case RacerState(raceId, data) => publish(_.room(raceId.into(RoomId)), ClientIn.racerState(data))
    case msg                      => roomHandler(msg)

  private def tellRoomVersion(
      roomId: RoomId,
      version: SocketVersion,
      troll: IsTroll,
      payload: JsonString
  ): Unit =
    tellRoomVersion(roomId, ClientIn.Versioned(payload, version, troll))

  private def tellRoomVersion(roomId: RoomId, versioned: ClientIn.Versioned): Unit =
    History.room.add(roomId, versioned)
    publish(_.room(roomId), versioned)

  private def tellRoomVersionBatch(roomId: RoomId, batch: NonEmptyList[ClientIn.Versioned]): Unit =
    if batch.tail.isEmpty then tellRoomVersion(roomId, batch.head)
    else
      Monitor.handler.batch.record(batch.size)
      History.room.add(roomId, batch)
      publish(_.room(roomId), ClientIn.VersionedBatch(batch))

  private val roomHandler: Emit[LilaOut] =
    case TellRoomVersion(roomId, version, troll, payload) => tellRoomVersion(roomId, version, troll, payload)
    case TellRoomChat(roomId, version, troll, payload) =>
      tellRoomVersion(roomId, version, troll, payload)
      publish(_.externalChat(roomId), ClientIn.Payload(payload))
    case TellRoom(roomId, payload) => publish(_.room(roomId), ClientIn.Payload(payload))
    case RoomStop(roomId)          => History.room.stop(roomId)

    case site: SiteOut => siteHandler(site)
    case msg           => logger.warn(s"Unhandled room: $msg")

  private def roomBoot(
      filter: Mongo => Mongo.IdFilter,
      lilaIn: Emit[LilaIn.RoomSetVersions]
  ): Unit =
    val versions = History.room.allVersions
    filter(mongo)(versions.map(_._1)).foreach: ids =>
      lilaIn(LilaIn.RoomSetVersions(versions.filter(v => ids(v._1))))

  lila.setHandlers:
    case Lila.chans.round.out     => roundHandler
    case Lila.chans.site.out      => siteHandler
    case Lila.chans.lobby.out     => lobbyHandler
    case Lila.chans.tour.out      => tourHandler
    case Lila.chans.swiss.out     => swissHandler
    case Lila.chans.simul.out     => simulHandler
    case Lila.chans.study.out     => studyHandler
    case Lila.chans.team.out      => teamHandler
    case Lila.chans.challenge.out => roomHandler
    case Lila.chans.racer.out     => racerHandler
    case chan                     => in => logger.warn(s"Unknown channel $chan sent $in")
