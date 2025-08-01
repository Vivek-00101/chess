package lila.round.caesar

import chess.{ Color, Piece, Square, Ply }
import chess.variant.VariantCaesar.{ caesarData, withCaesarData }
import chess.variant.CaesarVariantCompanion.withNextSwitchColor
import lila.core.game.Game
import lila.core.id.GameId
import lila.game.Progress
import lila.round.GameProxy
import scala.concurrent.{ ExecutionContext, Future }
import scala.util.{ Failure, Success, Try }
import lila.common.{ Fu, funit, fuccess, fufail }

import java.util.UUID

final class CaesarSwitchHandler(
    eventManager: CaesarEventManager
)(using ExecutionContext)(using proxy: GameProxy):

  private val logger = lila.round.logger.branch("CaesarSwitch")

  def checkForSwitch(game: Game): Fu[Option[CaesarSwitchResult]] = {
    if (game.variant != chess.variant.VariantCaesar) {
      return fuccess(None)
    }

    game.position.caesarData match {
      case Some(data) =>
        if (shouldTriggerSwitch(game, data)) {
          logger.info(s"[CAESAR] Switch time detected for game ${game.id}")
          triggerSwitch(game, data).map(Some(_))
        } else {
          fuccess(None)
        }
      case None =>
        logger.warn(s"[CAESAR] No Caesar data found for switch check in game ${game.id}")
        fuccess(None)
    }
  }

  def handleSwitchRequest(game: Game, switchColor: Color): Fu[CaesarSwitchResult] = {
    if (game.variant != chess.variant.VariantCaesar) {
      return fufail(new IllegalArgumentException("Switch request for non-Caesar game"))
    }

    game.position.caesarData match {
      case Some(data) =>
        if (canPlayerInitiateSwitch(data)) {
          processPlayerInitiatedSwitch(game, data, switchColor)
        } else {
          logger.warn(s"[CAESAR] Player-initiated switch not allowed")
          fuccess(CaesarSwitchResult.NotAllowed("Player-initiated switches not enabled"))
        }
      case None =>
        fufail(new IllegalStateException("Caesar data missing for switch request"))
    }
  }

  def executeSwitch(game: Game, square: Square): Fu[CaesarSwitchResult] = {
    try {
      val originalPosition = game.position
      val switchedPosition = chess.variant.VariantCaesar.switchPiece(originalPosition, square)
      
      switchedPosition.caesarData match {
        case Some(caesarData) =>
          val currentPly = Ply(game.chess.ply.value)
          val updatedData = caesarData.copy(lastSwitchPly = Some(currentPly))
          
          // Clear pending switch and update switch color for next time
          val clearedData = updatedData.copy(pendingSwitch = None)
          val finalData = withNextSwitchColor(clearedData, caesarData.pendingSwitch.map(_._3).getOrElse(Color.White))
          
          val finalPosition = switchedPosition.withCaesarData(finalData)
          val updatedGame = game.copy(chess = game.chess.copy(position = finalPosition))
          
          proxy.saveAndFlush(Progress(updatedGame)).map { _ =>
            logger.info(s"[CAESAR] Switch executed successfully at $square")
            CaesarSwitchResult.Success(square, finalData)
          }
        case None =>
          logger.error(s"[CAESAR] Caesar data missing after switch execution")
          fuccess(CaesarSwitchResult.Failed("Caesar data missing after switch"))
      }
    } catch {
      case e: Exception =>
        logger.error(s"[CAESAR] Error executing switch at $square: ${e.getMessage}", e)
        fuccess(CaesarSwitchResult.Failed(s"Switch execution failed: ${e.getMessage}"))
    }
  }

  def handleFailedSwitch(game: Game, reason: String): Fu[Unit] = {
    game.position.caesarData match {
      case Some(data) =>
        val currentPly = Ply(game.chess.ply.value)
        val clearedData = data.copy(
          pendingSwitch = None,
          lastSwitchPly = Some(currentPly)
        )
        
        val updatedPosition = game.position.withCaesarData(clearedData)
        val updatedGame = game.copy(chess = game.chess.copy(position = updatedPosition))
        
        proxy.save(Progress(updatedGame)).map { _ =>
          logger.info(s"[CAESAR] Failed switch handled: $reason")
          eventManager.publishNoSwitchAvailable(game.id, reason)
        }
      case None =>
        logger.warn(s"[CAESAR] No Caesar data to clear for failed switch")
        funit
    }
  }

  // Private helper methods
  private def shouldTriggerSwitch(game: Game, data: chess.variant.CaesarVariantCompanion.CaesarData): Boolean = {
    val isSwitchTime = chess.variant.VariantCaesar.isSwitchTime(game.position)
    val hasNoPendingSwitch = data.pendingSwitch.isEmpty
    val noActiveEvents = !eventManager.hasActiveEvent
    
    // Check for stale pending switches
    val hasStaleSwitch = data.pendingSwitch.exists { case (_, expiryTime, _) =>
      System.currentTimeMillis() > expiryTime
    }
    
    if (hasStaleSwitch) {
      logger.warn(s"[CAESAR] Found stale pending switch - will be cleared")
      clearStaleSwitch(game, data)
    }
    
    val shouldTrigger = isSwitchTime && hasNoPendingSwitch && noActiveEvents
    
    logger.info(s"[CAESAR] Switch evaluation: isSwitchTime=$isSwitchTime, hasNoPendingSwitch=$hasNoPendingSwitch, noActiveEvents=$noActiveEvents, result=$shouldTrigger")
    
    shouldTrigger
  }

  private def clearStaleSwitch(game: Game, data: chess.variant.CaesarVariantCompanion.CaesarData): Unit = {
    val clearedData = data.copy(pendingSwitch = None)
    val clearedPosition = game.position.withCaesarData(clearedData)
    val clearedGame = game.copy(chess = game.chess.copy(position = clearedPosition))
    proxy.save(Progress(clearedGame))
  }

  private def triggerSwitch(game: Game, data: chess.variant.CaesarVariantCompanion.CaesarData): Fu[CaesarSwitchResult] = {
    val switchColor = data.switchColor.getOrElse(Color.Black)
    logger.info(s"[CAESAR] Using switchColor for switch: $switchColor")
    
    // Send pre-Caesar state to freeze movement
    eventManager.publishPreCaesarState(
      freezeTime = "immediate",
      players = "both",
      switchColor = switchColor,
      message = "Caesar piece selection in progress..."
    )
    
    // Get eligible pieces for switching
    getEligiblePieces(game.position, data) match {
      case Nil =>
        logger.info(s"[CAESAR] No eligible pieces found for switch")
        handleFailedSwitch(game, "No eligible pieces available for switching").map { _ =>
          CaesarSwitchResult.NoEligiblePieces
        }
      case eligiblePieces =>
        logger.info(s"[CAESAR] Found ${eligiblePieces.size} eligible pieces")
        processPieceSelection(game, data, eligiblePieces, switchColor)
    }
  }

  private def getEligiblePieces(position: chess.Position, data: chess.variant.CaesarVariantCompanion.CaesarData): List[Square] = {
    data.switchSubType match {
      case chess.variant.CaesarVariantCompanion.SingleSideSwitch =>
        val switchColor = data.switchColor.getOrElse(Color.Black)
        chess.variant.VariantCaesar.getEligiblePieces(position, switchColor)
      case chess.variant.CaesarVariantCompanion.DoubleSideSwitch =>
        val whiteEligible = chess.variant.VariantCaesar.getEligiblePieces(position, Color.White)
        val blackEligible = chess.variant.VariantCaesar.getEligiblePieces(position, Color.Black)
        whiteEligible ++ blackEligible
    }
  }

  private def processPieceSelection(game: Game, data: chess.variant.CaesarVariantCompanion.CaesarData, 
                                   eligiblePieces: List[Square], switchColor: Color): Fu[CaesarSwitchResult] = {
    
    // Use Future for non-blocking piece selection
    Future {
      selectBestPiece(game.position, data, eligiblePieces)
    }.flatMap {
      case Some(selectedSquare) =>
        startCountdownForPiece(game, selectedSquare, switchColor)
      case None =>
        logger.info(s"[CAESAR] No suitable piece after evaluation")
        handleFailedSwitch(game, "No suitable pieces within probability threshold").map { _ =>
          CaesarSwitchResult.NoSuitablePieces
        }
    }.recover {
      case ex: Exception =>
        logger.error(s"[CAESAR] Error in piece selection: ${ex.getMessage}", ex)
        handleFailedSwitch(game, s"Piece selection error: ${ex.getMessage}")
        CaesarSwitchResult.Failed(ex.getMessage)
    }
  }

  private def selectBestPiece(position: chess.Position, data: chess.variant.CaesarVariantCompanion.CaesarData, 
                             eligiblePieces: List[Square]): Option[Square] = {
    try {
      // Set up evaluation service
      val switchService = new chess.variant.CaesarSwitchService()
      val stockfishClient = new chess.variant.SimpleStockfishClient()
      switchService.setStockfishClient(stockfishClient)
      stockfishClient.initialize()
      
      val switchType = data.switchSubType match {
        case chess.variant.CaesarVariantCompanion.SingleSideSwitch => "SingleSideSwitch"
        case chess.variant.CaesarVariantCompanion.DoubleSideSwitch => "DoubleSideSwitch"
      }
      
      logger.info(s"[CAESAR] Evaluating $switchType with ${eligiblePieces.size} pieces")
      
      // Execute switch synchronously (this method should return Option[Square] directly)
      val result = switchService.executeSwitch(position, switchType, chess.variant.VariantCaesar)
      
      // Since this returns a Future, we need to wait for it or change the method signature
      import scala.concurrent.Await
      import scala.concurrent.duration._
      
      val finalResult = Await.result(result, 10.seconds)
      
      if (finalResult.success && finalResult.switchedPieces.nonEmpty) {
        Some(finalResult.switchedPieces.head)
      } else {
        logger.info(s"[CAESAR] Evaluation failed: ${finalResult.reason.getOrElse("Unknown")}")
        None
      }
    } catch {
      case e: Exception =>
        logger.error(s"[CAESAR] Error in piece evaluation: ${e.getMessage}", e)
        None
    }
  }

  private def startCountdownForPiece(game: Game, square: Square, switchColor: Color): Fu[CaesarSwitchResult] = {
    val piece = game.position.pieceAt(square).getOrElse(chess.Piece(switchColor, chess.Pawn))
    val traceId = UUID.randomUUID().toString
    
    eventManager.handleCountdownStart(
      gameId = game.id,
      square = square,
      piece = piece,
      pieceColor = switchColor,
      remainingSeconds = 10,
      traceId = traceId
    ).map { _ =>
      CaesarSwitchResult.CountdownStarted(square, piece, switchColor, traceId)
    }
  }

  private def canPlayerInitiateSwitch(data: chess.variant.CaesarVariantCompanion.CaesarData): Boolean = {
    data.switchMode == chess.variant.CaesarVariantCompanion.PlayerInitiated &&
    data.pendingSwitch.isEmpty
  }

  private def processPlayerInitiatedSwitch(game: Game, data: chess.variant.CaesarVariantCompanion.CaesarData, 
                                          switchColor: Color): Fu[CaesarSwitchResult] = {
    logger.info(s"[CAESAR] Processing player-initiated switch for $switchColor")
    // Implementation for player-initiated switches
    // This would follow similar pattern to automatic switches
    triggerSwitch(game, data)
  }

// Result types for switch operations
sealed trait CaesarSwitchResult

object CaesarSwitchResult:
  case class Success(square: Square, data: chess.variant.CaesarVariantCompanion.CaesarData) extends CaesarSwitchResult
  case class CountdownStarted(square: Square, piece: Piece, color: Color, traceId: String) extends CaesarSwitchResult
  case object NoEligiblePieces extends CaesarSwitchResult
  case object NoSuitablePieces extends CaesarSwitchResult
  case class NotAllowed(reason: String) extends CaesarSwitchResult
  case class Failed(reason: String) extends CaesarSwitchResult 