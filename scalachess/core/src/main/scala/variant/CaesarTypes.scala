package chess
package variant

import chess.{ Square, Color }
import scala.concurrent.Future

// Stockfish client trait for integration
trait StockfishClient {
  def initialize(): Future[Unit]
  def calculateWinningProbability(fen: String, color: Color): Future[Double]
}

// Result of a switch operation
case class SwitchResult(
  success: Boolean,
  switchedPieces: List[Square],
  blockedByToken: Boolean,
  reason: Option[String]
)

// Candidate piece for switching
case class SwitchCandidate(
  square: Square,
  piece: String,
  color: Color,
  winProbabilityBefore: Double,
  winProbabilityAfter: Double,
  probabilityChange: Double,
  isEligible: Boolean
) 