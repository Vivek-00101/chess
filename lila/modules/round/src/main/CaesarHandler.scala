package lila.round

import lila.core.game.Game
import chess.{ Color, MoveOrDrop }
import lila.core.id.GameId
import lila.game.Progress
import lila.core.game.Pov
import lila.round.caesar.{ CaesarEventManager, CaesarSwitchHandler, CaesarMoveHandler, CaesarProtocol }
import lila.round.{ Messenger, RoundSocket, GameProxy }
import lila.common.{ Fu, funit, fuccess, fufail }
import scala.concurrent.ExecutionContext



final class CaesarHandler(
    messenger: Messenger,
    roundSocket: RoundSocket
)(using ExecutionContext):

  private val logger = lila.round.logger.branch("Caesar")

  // Caesar components - these will be injected through dependency injection
  private var eventManager: Option[CaesarEventManager] = None
  private var switchHandler: Option[CaesarSwitchHandler] = None
  private var moveHandler: Option[CaesarMoveHandler] = None

  def initializeComponents(
      eventMgr: CaesarEventManager,
      switchHndlr: CaesarSwitchHandler,
      moveHndlr: CaesarMoveHandler
  ): Unit = {
    eventManager = Some(eventMgr)
    switchHandler = Some(switchHndlr)
    moveHandler = Some(moveHndlr)
    logger.info(s"[CAESAR] Handler components initialized")
  }

  def handleTokenClick(game: Game, tokenId: String, color: Color): Fu[Events] = {
    try {
      if (game.variant == chess.variant.VariantCaesar) {
        logger.info(s"[CAESAR] Token $tokenId clicked by ${color.name}")
        
        // Send system message
        messenger.system(game, s"Token $tokenId used by ${color.name}")
        
        // Delegate to event manager for token processing
        eventManager match {
          case Some(mgr) =>
            // Extract index from tokenId (assuming format like "token_0", "token_1", etc.)
            val index = try {
              tokenId.split("_").lastOption.map(_.toInt).getOrElse(0)
            } catch {
              case _: NumberFormatException => 0
            }
            
            mgr.handleTokenUsage(game.id, color, index).map { _ =>
              // Return events for immediate response
              List(
                EventBuilder.clockStop(game, color),
                EventBuilder.tokenUsed(tokenId, color)
              )
            }
          case None =>
            logger.error(s"[CAESAR] Event manager not initialized")
            fuccess(Nil)
        }
      } else {
        fuccess(Nil)
      }
    } catch {
      case e: Exception =>
        logger.error(s"[CAESAR] handleTokenClick failed: ${e.getMessage}", e)
        fuccess(Nil)
    }
  }

  def validateMove(game: Game, color: Color): Either[String, Unit] = {
    moveHandler match {
      case Some(handler) => handler.validateMove(game, color)
      case None =>
        logger.error(s"[CAESAR] Move handler not initialized")
        Left("Caesar move handler not available")
    }
  }

  def handlePostMove(round: RoundAsyncActor, pov: Pov, progress: Progress, moveOrDrop: chess.MoveOrDrop)(using proxy: GameProxy): Fu[List[lila.core.game.Event]] = {
    moveHandler match {
      case Some(handler) => handler.processPostMove(round, pov, progress, moveOrDrop)
      case None =>
        logger.error(s"[CAESAR] Move handler not initialized")
        fuccess(Nil)
    }
  }

  def handleSwitchRequest(game: Game, color: Color): Fu[Unit] = {
    switchHandler match {
      case Some(handler) =>
        handler.handleSwitchRequest(game, color).map { result =>
          logger.info(s"[CAESAR] Switch request result: $result")
        }
      case None =>
        logger.error(s"[CAESAR] Switch handler not initialized")
        funit
    }
  }

  def startTimeScheduler(gameId: GameId): Unit = {
    eventManager.foreach(_.startTimeScheduler(gameId))
  }

  def stopTimeScheduler(): Unit = {
    eventManager.foreach(_.stopTimeScheduler())
  }

  // Helper method to check if Caesar components are ready
  def isReady: Boolean = {
    eventManager.isDefined && switchHandler.isDefined && moveHandler.isDefined
  } 