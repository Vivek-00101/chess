package lila.round.caesar

import akka.actor.Scheduler
import chess.{ Color, Piece, Square }
import lila.core.game.Game
import lila.core.id.GameId
import lila.core.round.*
import lila.core.socket.SocketSend
import lila.game.{ Progress }
import lila.round.{ GameProxy, RoundAsyncActor }
import scala.concurrent.ExecutionContext
import lila.common.{ Fu, funit, fuccess, fufail }
import chess.variant.VariantCaesar.{ caesarData, withCaesarData }
import chess.variant.CaesarVariantCompanion

import CaesarProtocol.In.*
import CaesarProtocol.Out.*



final class CaesarRoundDelegate(
    gameId: GameId,
    socketSend: SocketSend,
    scheduler: Scheduler
)(using ExecutionContext)(using proxy: GameProxy):

  private val logger = lila.round.logger.branch("CaesarDelegate")

  // Initialize Caesar components
  private val eventManager = new CaesarEventManager(socketSend, scheduler)
  private val switchHandler = new CaesarSwitchHandler(eventManager)
  private val moveHandler = new CaesarMoveHandler(eventManager, switchHandler)

  def handleCaesarMessage(message: Any, round: RoundAsyncActor): Fu[List[lila.core.game.Event]] = {
    message match {
      // Token usage
      case CaesarTokenUsed(gId, color, index) if gId == gameId =>
        logger.info(s"[CAESAR] Handling token usage: $color, index $index")
        eventManager.handleTokenUsage(gameId, color, index).map(_ => Nil)

      // Player-initiated switch
      case CaesarPlayerInitiatedSwitch(gId, color) if gId == gameId =>
        logger.info(s"[CAESAR] Handling player-initiated switch: $color")
        proxy.withGame { game =>
          switchHandler.handleSwitchRequest(game, color).map(_ => Nil)
        }

      // Event ready
      case CaesarEventReady(gId, traceId) if gId == gameId =>
        logger.info(s"[CAESAR] Handling event ready: $traceId")
        eventManager.handleEventReady(gameId, traceId)
        fuccess(Nil)

      // Token decision
      case CaesarTokenDecision(gId, traceId, tokenUsed) if gId == gameId =>
        logger.info(s"[CAESAR] Handling token decision: $traceId, used: $tokenUsed")
        // This would be handled by event manager
        fuccess(Nil)

      // Timer sync
      case CaesarTimerSync(gId) if gId == gameId =>
        logger.info(s"[CAESAR] Handling timer sync")
        handleTimerSync()
        fuccess(Nil)

      // Pre-Caesar state
      case preCaesar: PreCaesarState if preCaesar.gameId == gameId =>
        logger.info(s"[CAESAR] Handling pre-Caesar state")
        eventManager.publishPreCaesarState(
          preCaesar.freezeTime,
          preCaesar.players,
          preCaesar.switchColor,
          preCaesar.message
        )
        fuccess(Nil)

      // Countdown start
      case CaesarCountdownStart(gId, square, piece, pieceColor, remainingSeconds, traceId) if gId == gameId =>
        logger.info(s"[CAESAR] Handling countdown start: $square, $piece, $pieceColor")
        eventManager.handleCountdownStart(gameId, square, piece, pieceColor, remainingSeconds, traceId)
          .map(_ => Nil)

      // Countdown expired
      case CaesarCountdownExpired(gId, pieceColor) if gId == gameId =>
        logger.info(s"[CAESAR] Handling countdown expired: $pieceColor")
        eventManager.handleCountdownExpired(gameId, pieceColor).map(_ => Nil)

      // No switch available
      case CaesarNoSwitchAvailable(gId, message) if gId == gameId =>
        logger.info(s"[CAESAR] Handling no switch available: $message")
        eventManager.publishNoSwitchAvailable(gameId, message)
        fuccess(Nil)

      // Color change (legacy - might be removed)
      case CaesarColorChange(gId, square, oldPiece, newPiece, caesarDataOpt) if gId == gameId =>
        logger.info(s"[CAESAR] Handling color change: $square: $oldPiece -> $newPiece")
        handleColorChange(square, oldPiece, newPiece, caesarDataOpt)

      case _ =>
        logger.warn(s"[CAESAR] Unhandled Caesar message: $message")
        fuccess(Nil)
    }
  }

  def initializeForGame(game: Game): Unit = {
    if (game.variant == chess.variant.VariantCaesar) {
      logger.info(s"[CAESAR] Initializing Caesar delegate for game ${game.id}")
      
      game.position.caesarData.foreach { data =>
        if (data.switchMode == chess.variant.CaesarVariantCompanion.TimeBasedSwitch) {
          logger.info(s"[CAESAR] Starting time scheduler for time-based game")
          
          // Initialize lastSwitchTime if not present
          if (data.lastSwitchTime.isEmpty) {
            val currentTime = System.currentTimeMillis()
            val updatedData = data.copy(lastSwitchTime = Some(currentTime))
            val updatedPosition = game.position.withCaesarData(updatedData)
            val updatedGame = game.copy(chess = game.chess.copy(position = updatedPosition))
            proxy.save(Progress(updatedGame))
          }
          
          eventManager.startTimeScheduler(gameId)
        }
      }
    }
  }

  def cleanup(): Unit = {
    logger.info(s"[CAESAR] Cleaning up Caesar delegate for game $gameId")
    eventManager.stopTimeScheduler()
  }

  def getEventManager: CaesarEventManager = eventManager
  def getSwitchHandler: CaesarSwitchHandler = switchHandler
  def getMoveHandler: CaesarMoveHandler = moveHandler

  // Private helper methods
  private def handleTimerSync(): Unit = {
    proxy.withGameOptionSync { game =>
      if (game.variant == chess.variant.VariantCaesar && game.playable) {
        game.position.caesarData.foreach { data =>
          data.pendingSwitch.foreach { case (square, expiryTime, pieceColor) =>
            val remainingTime = math.max(0, (expiryTime - System.currentTimeMillis()) / 1000).toInt
            if (remainingTime > 0) {
              logger.info(s"[CAESAR] Timer sync: $remainingTime seconds remaining")
              val switchSubType = data.switchSubType.toString
              // Publish timer sync response
              val messageJson = lila.round.RoundSocket.Protocol.Out.caesarStartSwitch(
                gameId.value, 
                List(square.key), 
                pieceColor.name, 
                remainingTime, 
                switchSubType
              )
              socketSend.exec(messageJson)
            }
          }
        }
      }
    }
  }

  private def handleColorChange(
      square: Square,
      oldPiece: Piece,
      newPiece: Piece,
      caesarDataOpt: Option[chess.variant.CaesarVariantCompanion.CaesarData]
  ): Fu[List[lila.core.game.Event]] = {
    proxy.withGame { game =>
      logger.info(s"[CAESAR] Processing color change for game ${game.id}")
      
      caesarDataOpt.foreach { data =>
        // Update game state with new Caesar data
        val updatedPosition = game.position.withCaesarData(data)
        val updatedGame = game.copy(chess = game.chess.copy(position = updatedPosition))
        
        proxy.saveAndFlush(Progress(updatedGame)).foreach { _ =>
          logger.info(s"[CAESAR] Color change saved successfully")
        }
        
        // Check for pending switches and handle countdown starts
        data.pendingSwitch.foreach { case (countdownSquare, expiryTime, pieceColor) =>
          val remainingTime = math.max(0, (expiryTime - System.currentTimeMillis()) / 1000).toInt
          logger.info(s"[CAESAR] Countdown detected: $remainingTime seconds remaining")
        }
      }
      
      fuccess(Nil)
    }
  } 