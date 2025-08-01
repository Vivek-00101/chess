package lila.round.caesar

import chess.{ Color, Piece, Square }
import lila.core.id.GameId
import lila.core.round.*

// Caesar-specific protocol messages
object CaesarProtocol:

  // Input messages (from clients/other actors to Caesar handlers)
  object In:
    
    case class CaesarTokenUsed(gameId: GameId, color: Color, index: Int)
    case class CaesarPlayerInitiatedSwitch(gameId: GameId, color: Color)
    case class CaesarEventReady(gameId: GameId, traceId: String)
    case class CaesarTokenDecision(gameId: GameId, traceId: String, tokenUsed: Boolean)
    case class CaesarTimerSync(gameId: GameId)
    case class PreCaesarState(
      gameId: GameId,
      freezeTime: String,
      players: String,
      switchColor: Color,
      message: String
    )

  // Output events (from Caesar handlers to clients)
  object Out:
    
    case class CaesarCountdownStart(
      gameId: GameId,
      square: Square,
      piece: Piece,
      pieceColor: Color,
      remainingSeconds: Int,
      traceId: String
    )
    
    case class CaesarCountdownExpired(
      gameId: GameId,
      pieceColor: Color
    )
    
    case class CaesarNoSwitchAvailable(
      gameId: GameId,
      message: String
    )
    
    case class CaesarColorChange(
      gameId: GameId,
      square: Square,
      oldPiece: Piece,
      newPiece: Piece,
      caesarDataOpt: Option[chess.variant.CaesarVariantCompanion.CaesarData]
    )

  // Internal Caesar state management
  case class CaesarGameState(
    gameId: GameId,
    eventManager: CaesarEventManager,
    switchHandler: CaesarSwitchHandler,
    moveHandler: CaesarMoveHandler
  )

  // Caesar error types
  sealed trait CaesarError extends Exception
  case class CaesarValidationError(message: String) extends CaesarError
  case class CaesarSwitchError(message: String) extends CaesarError
  case class CaesarTokenError(message: String) extends CaesarError 