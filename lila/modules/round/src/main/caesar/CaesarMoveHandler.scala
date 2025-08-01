package lila.round.caesar

import chess.{ Color, MoveOrDrop }
import chess.variant.VariantCaesar.caesarData
import lila.core.game.Game
import lila.core.round.*
import lila.game.Progress
import lila.core.game.Pov
import lila.round.{ GameProxy, RoundAsyncActor }
import scala.concurrent.ExecutionContext
import lila.common.{ Fu, funit, fuccess, fufail }



final class CaesarMoveHandler(
    eventManager: CaesarEventManager,
    switchHandler: CaesarSwitchHandler
)(using ExecutionContext)(using proxy: GameProxy):

  private val logger = lila.round.logger.branch("CaesarMove")

  def validateMove(game: Game, color: Color): Either[String, Unit] = {
    if (game.variant != chess.variant.VariantCaesar) {
      return Right(())
    }

    val position = game.position
    position.caesarData match {
      case Some(data) =>
        val hasPendingSwitch = data.pendingSwitch.isDefined
        
        logger.info(s"[CAESAR] Move validation for game ${game.id}, player: $color, hasPendingSwitch: $hasPendingSwitch")
        
        if (hasPendingSwitch) {
          val remainingTime = data.getActiveSwitchInfo.map(_._3).getOrElse(0)
          val pieceColor = data.pendingSwitch.map(_._3).getOrElse(chess.Color.White)
          val timeText = if (remainingTime > 0) s" ($remainingTime seconds remaining)" else ""
          val pieceText = s" (${pieceColor.name} piece switching)"
          
          logger.info(s"[CAESAR] 🚫 BLOCKING MOVE: Caesar countdown active$timeText$pieceText")
          Left(s"Moves are blocked during Caesar switch countdown$timeText$pieceText")
        } else {
          logger.info(s"[CAESAR] ✅ ALLOWING MOVE: No Caesar restrictions")
          Right(())
        }
      case None =>
        logger.error(s"[CAESAR] Caesar data missing from position for game ${game.id}")
        Left("Caesar data missing from game position")
    }
  }

  def processPostMove(round: RoundAsyncActor, pov: Pov, progress: Progress, 
                     moveOrDrop: MoveOrDrop): Fu[List[lila.core.game.Event]] = {
    if (progress.game.variant != chess.variant.VariantCaesar) {
      return fuccess(Nil) // Not a Caesar game, no special processing needed
    }

    logger.info(s"[CAESAR] Processing post-move for Caesar game ${progress.game.id}")
    
    switchHandler.checkForSwitch(progress.game).flatMap {
      case Some(switchResult) =>
        handleSwitchResult(round, switchResult)
      case None =>
        logger.info(s"[CAESAR] No switch triggered for this move")
        fuccess(Nil)
    }.recover {
      case e: Exception =>
        logger.error(s"[CAESAR] Error in post-move processing: ${e.getMessage}", e)
        Nil
    }
  }

  private def handleSwitchResult(round: RoundAsyncActor, result: CaesarSwitchResult): Fu[List[lila.core.game.Event]] = {
    import CaesarSwitchResult.*
    
    result match {
      case CountdownStarted(square, piece, color, traceId) =>
        logger.info(s"[CAESAR] Switch countdown started for $piece at $square")
        // Events will be sent by the event manager
        fuccess(Nil)
        
      case NoEligiblePieces =>
        logger.info(s"[CAESAR] No eligible pieces for switching")
        fuccess(Nil)
        
      case NoSuitablePieces =>
        logger.info(s"[CAESAR] No suitable pieces after evaluation")
        fuccess(Nil)
        
      case Failed(reason) =>
        logger.error(s"[CAESAR] Switch failed: $reason")
        fuccess(Nil)
        
      case Success(square, data) =>
        logger.info(s"[CAESAR] Switch completed successfully at $square")
        // Board update events will be handled by the switch handler
        fuccess(Nil)
        
      case NotAllowed(reason) =>
        logger.warn(s"[CAESAR] Switch not allowed: $reason")
        fuccess(Nil)
    }
  }

object CaesarMoveHandler:
  
  // Extension methods for easier access to Caesar data validation
  extension (game: Game)
    def isCaesarMoveBlocked: Boolean = 
      if (game.variant == chess.variant.VariantCaesar) {
        game.position.caesarData.exists(_.pendingSwitch.isDefined)
      } else false
      
    def caesarBlockingReason: Option[String] =
      if (game.variant == chess.variant.VariantCaesar) {
        game.position.caesarData.flatMap { data =>
          data.pendingSwitch.map { case (_, expiryTime, pieceColor) =>
            val remainingTime = math.max(0, (expiryTime - System.currentTimeMillis()) / 1000).toInt
            val timeText = if (remainingTime > 0) s" ($remainingTime seconds remaining)" else ""
            val pieceText = s" (${pieceColor.name} piece switching)"
            s"Moves are blocked during Caesar switch countdown$timeText$pieceText"
          }
        }
      } else None 