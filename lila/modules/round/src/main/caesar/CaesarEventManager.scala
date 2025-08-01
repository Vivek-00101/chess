package lila.round.caesar

import akka.actor.{ ActorSystem, Cancellable }
import chess.{ Color, Piece, Square }
import chess.variant.VariantCaesar.{ caesarData, withCaesarData }
import chess.variant.CaesarVariantCompanion.withNextSwitchColor
import lila.core.game.Game
import lila.core.id.GameId
import lila.core.round.*
import lila.game.{ Event as GameEvent, Progress }
import lila.core.game.Event
import lila.round.{ GameProxy, RoundSocket }
import play.api.libs.json.*
import scala.concurrent.{ ExecutionContext, Future }
import scala.concurrent.duration.*
import scala.util.{ Failure, Success }
import lila.common.{ Fu, funit }
import scalalib.extensions.so

import java.util.UUID

final class CaesarEventManager(
    socketSend: lila.core.socket.SocketSend,
    scheduler: akka.actor.Scheduler
)(using ExecutionContext)(using proxy: GameProxy):

  private val logger = lila.round.logger.branch("CaesarEvent")

  // Caesar event tracking
  private case class CaesarEventState(
    traceId: String,
    mode: String,
    ply: Int,
    time: Long,
    color: Option[Color],
    expiresAt: Long = System.currentTimeMillis() + 10000 // 10 second expiry
  )
  
  private var activeCaesarEvents: Map[String, CaesarEventState] = Map.empty
  private var processedTokenRequests: Map[String, Long] = Map.empty
  private var tokenProcessingLock: Boolean = false

  // Caesar time scheduler for time-based switches
  private var caesarTimeScheduler: Option[Cancellable] = None
  private var caesarCountdownChecker: Option[Cancellable] = None
  private var caesarCountdownScheduler: Option[Cancellable] = None

  def startTimeScheduler(gameId: GameId): Unit = {
    stopTimeScheduler()
    caesarTimeScheduler = Some(
      scheduler.scheduleWithFixedDelay(15.seconds, 15.seconds) { () =>
        proxy.withGameOptionSync { game =>
          handleTimeBasedCheck(game)
        }
      }
    )
    logger.info(s"[CAESAR] Caesar time scheduler started for game $gameId")
  }

  def stopTimeScheduler(): Unit = {
    caesarTimeScheduler.foreach { s =>
      s.cancel()
      logger.info(s"[CAESAR] Caesar time scheduler stopped")
    }
    caesarTimeScheduler = None
    
    caesarCountdownChecker.foreach(_.cancel())
    caesarCountdownChecker = None
    
    caesarCountdownScheduler.foreach(_.cancel())
    caesarCountdownScheduler = None
  }

  def handleEventReady(gameId: GameId, traceId: String): Unit = {
    proxy.withGameOptionSync { game =>
      if (game.variant == chess.variant.VariantCaesar && game.playable) {
        processEventReady(game, traceId)
      }
    }
  }

  def handleTokenUsage(gameId: GameId, color: Color, index: Int): Fu[Unit] = {
    if (tokenProcessingLock) {
      logger.info(s"[CAESAR] Token processing already in progress, ignoring duplicate request for $color")
      return funit
    }

    tokenProcessingLock = true
    val requestKey = s"${gameId.value}_${color.name}"
    val now = System.currentTimeMillis()

    // Check for duplicates
    processedTokenRequests.get(requestKey) match {
      case Some(lastTime) if (now - lastTime) < 3000 =>
        logger.info(s"[CAESAR] Duplicate token request ignored for $color")
        tokenProcessingLock = false
        funit
      case _ =>
        processedTokenRequests = processedTokenRequests.updated(requestKey, now)
        cleanupOldRequests(now)
        
        try {
          proxy.withGame { game =>
            processTokenUsage(game, color, index)
          }.andThen { case _ =>
            tokenProcessingLock = false
          }
        } catch {
          case e: Exception =>
            tokenProcessingLock = false
            logger.error(s"[CAESAR] Error in token usage: ${e.getMessage}", e)
            funit
        }
    }
  }

  def handleCountdownStart(gameId: GameId, square: Square, piece: Piece, pieceColor: Color, remainingSeconds: Int, traceId: String): Fu[Unit] = {
    logger.info(s"[CAESAR] Starting countdown: $piece at $square for $pieceColor, ${remainingSeconds}s")
    
    val eventState = CaesarEventState(
      traceId = traceId,
      mode = "MoveBasedSwitch",
      ply = 0,
      time = System.currentTimeMillis(),
      color = Some(pieceColor),
      expiresAt = System.currentTimeMillis() + 10000
    )
    activeCaesarEvents = activeCaesarEvents + (traceId -> eventState)
    
    // Update game state with pending switch
    proxy.withGame { game =>
      updateGameWithPendingSwitch(game, square, pieceColor, remainingSeconds * 1000)
    }.map { _ =>
      // Publish countdown started event
      publishCountdownStarted(gameId, square, remainingSeconds, pieceColor)
      
      // Start countdown scheduler
      startCountdownScheduler(gameId, pieceColor, remainingSeconds.seconds)
    }
  }

  def handleCountdownExpired(gameId: GameId, pieceColor: Color): Fu[Unit] = {
    val hasActiveEvent = activeCaesarEvents.exists { case (_, state) => 
      state.color.contains(pieceColor) 
    }
    
    if (!hasActiveEvent) {
      logger.info(s"[CAESAR] Countdown expired but no active event for $pieceColor")
      funit
    } else {
      proxy.withGame { game =>
        processSwitchExpiry(game, pieceColor)
      }.map { _ =>
        // Clean up active events
        activeCaesarEvents = activeCaesarEvents.filterNot { case (_, state) => 
          state.color.contains(pieceColor) 
        }
      }
    }
  }

  def hasActiveEvent: Boolean = {
    cleanupExpiredEvents()
    activeCaesarEvents.nonEmpty
  }

  def publishPreCaesarState(freezeTime: String, players: String, switchColor: Color, message: String): Unit = {
    logger.info(s"[CAESAR] Publishing pre-Caesar state: $freezeTime, $players, $switchColor")
    
    val preCaesarEvent = GameEvent.PreCaesarState(
      freezeTime = freezeTime,
      players = players,
      switchColor = switchColor,
      message = message
    )
    
    publishEvent(preCaesarEvent)
  }

  def publishNoSwitchAvailable(gameId: GameId, message: String): Unit = {
    logger.info(s"[CAESAR] Publishing no switch available: $message")
    
    val messageJson = Json.stringify(lila.round.Protocol.Out.caesarNoSwitchAvailable(gameId, message))
    socketSend.exec(messageJson)
    
    val event = GameEvent.CaesarNoSwitchAvailable(message)
    publishEvent(event)
  }

  // Private helper methods
  private def handleTimeBasedCheck(game: Game): Unit = {
    if (game.variant == chess.variant.VariantCaesar && game.playable) {
      game.position.caesarData.foreach { data =>
        if (data.switchMode == chess.variant.CaesarVariantCompanion.TimeBasedSwitch) {
          checkTimeBasedSwitch(game, data)
        }
      }
    }
  }

  private def checkTimeBasedSwitch(game: Game, data: chess.variant.CaesarVariantCompanion.CaesarData): Unit = {
    if (activeCaesarEvents.nonEmpty || data.pendingSwitch.isDefined) {
      logger.info(s"[CAESAR] Skipping time-based switch - active events or pending switch")
      return
    }

    data.lastSwitchTime match {
      case Some(lastTime) =>
        val timeDiff = System.currentTimeMillis() - lastTime
        if (timeDiff >= 15000) {
          logger.info(s"[CAESAR] Time-based switch triggered!")
          triggerTimeBasedSwitch(game, data)
        }
      case None =>
        logger.warn(s"[CAESAR] Unexpected: lastSwitchTime is None")
    }
  }

  private def triggerTimeBasedSwitch(game: Game, data: chess.variant.CaesarVariantCompanion.CaesarData): Unit = {
    val traceId = UUID.randomUUID().toString
    val eventState = CaesarEventState(
      traceId = traceId,
      mode = "TimeBasedSwitch",
      ply = game.chess.ply.value,
      time = System.currentTimeMillis(),
      color = Some(game.turnColor)
    )
    activeCaesarEvents = activeCaesarEvents + (traceId -> eventState)
    
    // Delegate to CaesarSwitchHandler for actual switching logic
    // This will be implemented when we create the switch handler
  }

  private def processEventReady(game: Game, traceId: String): Unit = {
    // Implementation for event ready processing
    logger.info(s"[CAESAR] Processing event ready: $traceId")
  }

  private def processTokenUsage(game: Game, color: Color, index: Int): Fu[Unit] = {
    if (game.variant != chess.variant.VariantCaesar) {
      logger.warn(s"[CAESAR] Token usage for non-Caesar game")
      return funit
    }

    game.position.caesarData match {
      case Some(data) =>
        if (validateTokenUsage(data, color)) {
          executeTokenUsage(game, data, color, index)
        } else {
          logger.warn(s"[CAESAR] Token usage validation failed")
          funit
        }
      case None =>
        logger.warn(s"[CAESAR] No caesarData found for token usage")
        funit
    }
  }

  private def validateTokenUsage(data: chess.variant.CaesarVariantCompanion.CaesarData, color: Color): Boolean = {
    val hasActiveEvent = data.pendingSwitch.isDefined
    val hasTokens = color.fold(data.whiteTokens, data.blackTokens) > 0
    val isCorrectPieceColor = data.pendingSwitch.exists(_._3 == color)
    
    hasActiveEvent && hasTokens && isCorrectPieceColor
  }

  private def executeTokenUsage(game: Game, data: chess.variant.CaesarVariantCompanion.CaesarData, 
                               color: Color, index: Int): Fu[Unit] = {
    val updatedData = updateTokenData(data, color, index)
    val finalData = withNextSwitchColor(updatedData, color)
    val currentPly = chess.Ply(game.chess.ply.value)
    val finalDataWithPly = finalData.copy(lastSwitchPly = Some(currentPly))
    
    val updatedPosition = game.position.withCaesarData(finalDataWithPly)
    val updatedGame = game.copy(chess = game.chess.copy(position = updatedPosition))
    
    proxy.save(Progress(updatedGame)).map { _ =>
      logger.info(s"[CAESAR] Token consumed for $color")
      
      // Clean up events and publish updates
      activeCaesarEvents = activeCaesarEvents.filterNot { case (_, state) => 
        state.color.contains(color) 
      }
      
      publishTokenUpdate(finalDataWithPly)
      publishSwitchBlocked(color)
    }
  }

  private def updateTokenData(data: chess.variant.CaesarVariantCompanion.CaesarData, 
                             color: Color, index: Int): chess.variant.CaesarVariantCompanion.CaesarData = {
    color match {
      case chess.White =>
        val newOrder = updateTokenOrder(data.whiteTokenClickedOrder, index, data.tokenClickOrder + 1)
        data.copy(
          whiteTokens = data.whiteTokens - 1,
          whiteTokenClickedOrder = newOrder,
          tokenClickOrder = data.tokenClickOrder + 1,
          pendingSwitch = None
        )
      case chess.Black =>
        val newOrder = updateTokenOrder(data.blackTokenClickedOrder, index, data.tokenClickOrder + 1)
        data.copy(
          blackTokens = data.blackTokens - 1,
          blackTokenClickedOrder = newOrder,
          tokenClickOrder = data.tokenClickOrder + 1,
          pendingSwitch = None
        )
    }
  }

  private def updateTokenOrder(order: List[Int], index: Int, newValue: Int): List[Int] = {
    if (index >= 0 && index < order.length) {
      order.updated(index, newValue)
    } else {
      logger.warn(s"[CAESAR] Invalid token index: $index")
      val fallbackIndex = order.indexOf(0)
      if (fallbackIndex >= 0) order.updated(fallbackIndex, newValue) else order
    }
  }

  private def updateGameWithPendingSwitch(game: Game, square: Square, pieceColor: Color, 
                                         durationMs: Long): Fu[Unit] = {
    game.position.caesarData.foreach { data =>
      val expiryTime = System.currentTimeMillis() + durationMs
      val updatedData = data.copy(
        pendingSwitch = Some((square, expiryTime, pieceColor))
      )
      val updatedPosition = game.position.withCaesarData(updatedData)
      val updatedGame = game.copy(chess = game.chess.copy(position = updatedPosition))
      proxy.save(Progress(updatedGame))
    }
    funit
  }

  private def processSwitchExpiry(game: Game, pieceColor: Color): Fu[Unit] = {
    game.position.caesarData.flatMap(_.pendingSwitch) match {
      case Some((square, _, switchingPieceColor)) if switchingPieceColor == pieceColor =>
        val switchedPosition = chess.variant.VariantCaesar.switchPiece(game.position, square)
        val updatedGame = game.copy(chess = game.chess.copy(position = switchedPosition))
        
        // Update Caesar data
        switchedPosition.caesarData.foreach { caesarData =>
          val currentPly = chess.Ply(game.chess.ply.value)
          val updatedData = caesarData.copy(lastSwitchPly = Some(currentPly))
          val clearedData = withNextSwitchColor(updatedData, pieceColor)
          val finalPosition = switchedPosition.withCaesarData(clearedData)
          val finalGame = updatedGame.copy(chess = updatedGame.chess.copy(position = finalPosition))
          
          proxy.saveAndFlush(Progress(finalGame)).map { _ =>
            publishBoardUpdate(finalGame)
          }
        }
        funit
      case _ => funit
    }
  }

  private def startCountdownScheduler(gameId: GameId, pieceColor: Color, duration: FiniteDuration): Unit = {
    caesarCountdownScheduler.foreach(_.cancel())
    val cancellable = scheduler.scheduleOnce(duration) {
      val stillActive = activeCaesarEvents.exists { case (_, state) =>
        state.color.contains(pieceColor)
      }
      if (stillActive) {
        logger.info(s"[CAESAR] Countdown expired - triggering switch")
        handleCountdownExpired(gameId, pieceColor)
      }
    }
    caesarCountdownScheduler = Some(cancellable)
  }

  private def cleanupExpiredEvents(): Unit = {
    val now = System.currentTimeMillis()
    val before = activeCaesarEvents.size
    activeCaesarEvents = activeCaesarEvents.filter { case (_, state) => state.expiresAt > now }
    val after = activeCaesarEvents.size
    if (before != after) {
      logger.info(s"[CAESAR] Cleaned up expired events: before=$before, after=$after")
    }
  }

  private def cleanupOldRequests(now: Long): Unit = {
    processedTokenRequests = processedTokenRequests.filter { case (_, timestamp) =>
      (now - timestamp) < 10000
    }
  }

  private def publishEvent(event: Event): Unit = {
    logger.info(s"[CAESAR] Publishing event: ${event.typ}")
    // Use the round socket versioning system for proper event delivery
    proxy.withGameOptionSync { game =>
      val gameId = game.id
      val messageJson = Json.stringify(lila.round.Protocol.Out.caesarEvent(
        gameId, 
        event.data.as[JsObject]
      ))
      socketSend.exec(messageJson)
    }
  }

  private def publishCountdownStarted(gameId: GameId, square: Square, countdown: Int, pieceColor: Color): Unit = {
    logger.info(s"[CAESAR] Publishing countdown started: $square, ${countdown}s, $pieceColor")
    
    // Send via RoundSocket Protocol for proper websocket delivery
    val messageJson = lila.round.RoundSocket.Protocol.Out.caesarStartSwitch(
      gameId.value, 
      List(square.key), 
      pieceColor.name, 
      countdown, 
      "countdown-started"
    )
    socketSend.exec(messageJson)
  }

  private def publishTokenUpdate(data: chess.variant.CaesarVariantCompanion.CaesarData): Unit = {
    logger.info(s"[CAESAR] Publishing token update: white=${data.whiteTokens}, black=${data.blackTokens}")
    
    // Send token update via RoundSocket Protocol
    proxy.withGameOptionSync { game =>
      val messageJson = lila.round.Protocol.Out.caesarTokenUpdate(
        game.id,
        data.whiteTokens,
        data.blackTokens,
        data.whiteTokenClickedOrder,
        data.blackTokenClickedOrder
      )
      socketSend.exec(messageJson)
    }
  }

  private def publishSwitchBlocked(color: Color): Unit = {
    logger.info(s"[CAESAR] Publishing switch blocked for: $color")
    
    // Send switch blocked message via RoundSocket Protocol
    proxy.withGameOptionSync { game =>
      val messageJson = lila.round.RoundSocket.Protocol.Out.caesarSwitchBlocked(
        game.id.value,
        "token", // Using "token" as square identifier for token-based blocks
        color.name
      )
      socketSend.exec(messageJson)
    }
  }

  private def publishBoardUpdate(game: Game): Unit = {
    logger.info(s"[CAESAR] Publishing board update for game: ${game.id}")
    
    // Create board update event with current game state
    val state = GameEvent.State(
      turns = game.ply,
      status = None,
      winner = game.position.winner,
      whiteOffersDraw = game.whitePlayer.isOfferingDraw,
      blackOffersDraw = game.blackPlayer.isOfferingDraw
    )
    
    val clockEvent = game.chess.clock.map(GameEvent.Clock.apply)
      .orElse(game.playableCorrespondenceClock.map(GameEvent.CorrespondenceClock.apply))
    
    val boardUpdateEvent = GameEvent.BoardUpdate(
      game.position,
      state,
      clockEvent,
      game.position.crazyData
    )
    
    publishEvent(boardUpdateEvent)
  } 