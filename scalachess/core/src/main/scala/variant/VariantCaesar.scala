package chess
package variant

import chess.{ Square, Color, Piece, Pawn, King, Rank, File, Ply, Move }

// Caesar variant implementation - simplified and focused on game logic only
class VariantCaesar extends Variant(
  id = Variant.Id(11),
  key = Variant.LilaKey("caesar"),
  uciKey = Variant.UciKey("caesar"),
  name = "Caesar",
  shortName = "Caesar",
  title = "Switch pieces between sides during gameplay with strategic token usage.",
  standardInitialPosition = true
):
  
  override val pieces: Map[Square, Piece] = Standard.pieces
  
  // Extension method for Position to handle Caesar data
  extension (pos: Position)
    def withCaesarData(data: CaesarVariantCompanion.CaesarData): Position = 
      try {
      pos.copy(history = pos.history.copy(caesarData = Some(data)))
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] withCaesarData failed: ${e.getMessage}")
          throw e
      }
    
    def caesarData: Option[CaesarVariantCompanion.CaesarData] =
      try {
      pos.history.caesarData
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] caesarData failed: ${e.getMessage}")
          None
      }
  
  // Get Caesar data from Position
  private def getCaesarData(position: Position): CaesarVariantCompanion.CaesarData = {
    try {
    position.caesarData.getOrElse(
      throw new IllegalStateException("Caesar data missing from position")
    )
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] getCaesarData failed: ${e.getMessage}")
        throw e
    }
  }
  
  // Update Caesar data in Position
  private def updateCaesarData(position: Position, data: CaesarVariantCompanion.CaesarData): Position = {
    try {
    position.withCaesarData(data)
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] updateCaesarData failed: ${e.getMessage}")
        throw e
    }
  }

  // ========== CORE GAME LOGIC ==========

  // Check if it's time for a switch based on the current mode
  def isSwitchTime(position: Position): Boolean = {
    try {
    val data = getCaesarData(position)
    val ply = position.history.ply
    
    // println(s"[CAESAR ISSWITCHTIME] Checking switch time:")
    // println(s"[CAESAR ISSWITCHTIME] - Current ply: $ply")
    // println(s"[CAESAR ISSWITCHTIME] - Switch mode: ${data.switchMode}")
    // println(s"[CAESAR ISSWITCHTIME] - Last switch ply: ${data.lastSwitchPly.map(_.value)}")
    // println(s"[CAESAR ISSWITCHTIME] - Pending switch: ${data.pendingSwitch.isDefined}")
    
    val result = data.switchMode match {
      case CaesarVariantCompanion.MoveBasedSwitch => 
        val shouldSwitch = shouldSwitchOnMove(Ply(ply), data.lastSwitchPly)
        println(s"[CAESAR ISSWITCHTIME] - MoveBasedSwitch result: $shouldSwitch")
        shouldSwitch
        
      case CaesarVariantCompanion.TimeBasedSwitch => 
        val shouldSwitch = shouldSwitchOnTime(data.lastSwitchTime)
        println(s"[CAESAR ISSWITCHTIME] - TimeBasedSwitch result: $shouldSwitch")
        shouldSwitch
        
      case CaesarVariantCompanion.PlayerInitiated => 
        println(s"[CAESAR ISSWITCHTIME] - PlayerInitiated result: false")
        false // Player-initiated switches are triggered by player action
        
      case CaesarVariantCompanion.RandomBasedSwitch => 
        val shouldSwitch = shouldSwitchRandomly(ply)
        println(s"[CAESAR ISSWITCHTIME] - RandomBasedSwitch result: $shouldSwitch")
        shouldSwitch
      }
    
    println(s"[CAESAR ISSWITCHTIME] - Final result: $result")
    result
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] isSwitchTime failed: ${e.getMessage}")
        false
    }
  }

  // Move-based switch logic
  private def shouldSwitchOnMove(currentPly: Ply, lastSwitchPly: Option[Ply]): Boolean = {
    try {
    val shouldSwitch = lastSwitchPly match {
      case None => currentPly.value >= 10 // First switch at move 10
      case Some(last) => (currentPly.value - last.value) >= 5 // Every 5 moves after
    }
    
    // Log switch timing for debugging - ALWAYS log, not just every 5 moves
      val moveDiff = lastSwitchPly.map(last => currentPly.value - last.value).getOrElse(currentPly.value)
      println(s"[CAESAR SWITCH TIMING] Current ply: ${currentPly.value}, Last switch ply: ${lastSwitchPly.map(_.value)}, Move diff: $moveDiff, Should switch: $shouldSwitch")
    
    shouldSwitch
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] shouldSwitchOnMove failed: ${e.getMessage}")
        false
    }
  }

  // Time-based switch logic
  private def shouldSwitchOnTime(lastSwitchTime: Option[Long]): Boolean = {
    try {
    lastSwitchTime match {
      case None => true // First switch immediately
      case Some(last) => (System.currentTimeMillis() - last) >= 15000 // Every 15 seconds
      }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] shouldSwitchOnTime failed: ${e.getMessage}")
        false
    }
  }

  // Random-based switch logic
  private def shouldSwitchRandomly(ply: Int): Boolean = {
    try {
    val random = new scala.util.Random()
    ply >= 5 && random.nextDouble() < 0.1 // 10% chance after move 5
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] shouldSwitchRandomly failed: ${e.getMessage}")
        false
    }
  }

  // Switch a piece to the opposite color
  def switchPiece(position: Position, square: Square): Position = {
    try {
    position.pieceAt(square) match {
      case Some(piece) =>
        // Create a new piece with the opposite color
        val newPiece = Piece(!piece.color, piece.role)
        // Place the new piece on the board
        position.board.replace(newPiece, square) match {
          case Some(newBoard) => 
            // Update the Caesar data with the switched piece
            val data = getCaesarData(position)

            // The next switch should be for the opposite color of the piece that was just switched
            val nextSwitchColor = data.switchColor match {
              case None => Some(!piece.color) // First switch - next will be opposite of switched piece
              case Some(currentColor) => Some(!currentColor) // Alternate colors
            }
            
            val newData = data.copy(
              switchedPieces = data.switchedPieces + square,
              switchColor = nextSwitchColor,
              // CRITICAL FIX: Don't update lastSwitchPly here - it should only be updated when switch is initiated
              // lastSwitchPly = Some(Ply(position.history.ply)),
              lastSwitchTime = Some(System.currentTimeMillis()),
              pendingSwitch = None
            )
            
            // Return position with updated board and history
            updateCaesarData(position.withBoard(newBoard), newData)
          case None => 
            position
        }
      case None => 
          position
      }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] switchPiece failed: ${e.getMessage}")
        position
    }
  }

  // Get eligible pieces for switching for a specific color
  def getEligiblePieces(position: Position, color: Color): List[Square] = {
    try {
    position.pieces.collect {
      case (square, piece) if piece.color == color && isEligibleForSwitch(position, square, piece) =>
        square
    }.toList
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] getEligiblePieces failed: ${e.getMessage}")
        List.empty
    }
  }

  // Check if a piece is eligible for switching
  private def isEligibleForSwitch(position: Position, square: Square, piece: Piece): Boolean = {
    try {
    // Kings cannot switch
    if (piece.role == King) return false
    
    // No switching from starting rank
    if (piece.color == Color.White && square.rank.value == 0) return false
    if (piece.color == Color.Black && square.rank.value == 7) return false
    
    // No pawn switching on first, penultimate, or final rank
    if (piece.role == Pawn) {
      if (piece.color == Color.White && (square.rank.value == 0 || square.rank.value == 6 || square.rank.value == 7)) return false
      if (piece.color == Color.Black && (square.rank.value == 0 || square.rank.value == 1 || square.rank.value == 7)) return false
    }
    
    // Cannot switch if within 2 squares of its own King
    val kingSquare = position.kingPosOf(piece.color)
    if (kingSquare.exists(king => square.xDist(king) <= 2 && square.yDist(king) <= 2)) return false
    
    // Cannot switch if it would result in a check
    if (wouldResultInCheck(position, square, piece)) return false
    
    // Piece that has already switched once cannot switch again
    val data = getCaesarData(position)
    if (data.switchedPieces.contains(square)) return false
    
    true
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] isEligibleForSwitch failed: ${e.getMessage}")
        false
    }
  }

  // Check if switching a piece would result in a check
  private def wouldResultInCheck(position: Position, square: Square, piece: Piece): Boolean = {
    try {
    // Create a temporary position with the piece switched
    val newPiece = Piece(!piece.color, piece.role)
    position.board.replace(newPiece, square) match {
      case Some(newBoard) =>
        val newPosition = position.withBoard(newBoard)
        newPosition.check.yes
      case None => false
      }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] wouldResultInCheck failed: ${e.getMessage}")
        false
    }
  }

  // Use a token to block a switch
  def useToken(position: Position, color: Color): Position = {
    try {
    val data = getCaesarData(position)
    val tokenCount = if (color == Color.White) data.whiteTokens else data.blackTokens
    
    if (tokenCount > 0) {
      val newData = if (color == Color.White) {
        data.copy(whiteTokens = data.whiteTokens - 1)
      } else {
        data.copy(blackTokens = data.blackTokens - 1)
      }
      updateCaesarData(position, newData)
    } else {
      position
      }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] useToken failed: ${e.getMessage}")
        position
    }
  }

  // Get token count for a color
  def getTokenCount(position: Position, color: Color): Int = {
    try {
    val data = getCaesarData(position)
    if (color == Color.White) data.whiteTokens else data.blackTokens
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] getTokenCount failed: ${e.getMessage}")
        0
    }
  }

  // Check if a player can initiate a switch
  def canInitiateSwitch(position: Position, color: Color): Boolean = {
    try {
    val data = getCaesarData(position)
    data.switchMode == CaesarVariantCompanion.PlayerInitiated &&
    !data.playerInitiatedUsed.contains(color) &&
    getTokenCount(position, color) > 0
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] canInitiateSwitch failed: ${e.getMessage}")
        false
    }
  }

  // Mark player-initiated switch as used
  def markPlayerInitiatedUsed(position: Position, color: Color): Position = {
    try {
    val data = getCaesarData(position)
    val newData = data.copy(
      playerInitiatedUsed = data.playerInitiatedUsed + color
    )
    updateCaesarData(position, newData)
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] markPlayerInitiatedUsed failed: ${e.getMessage}")
        position
    }
  }

  // ========== VARIANT OVERRIDES ==========

  // Override validMoves to ensure switch eligibility rules are enforced
  override def validMoves(position: Position): List[Move] =
    Standard.validMoves(position).filter(kingSafety)

  // Special end conditions specific to Caesar variant
  override def specialEnd(position: Position): Boolean = false

  // Special draw conditions specific to Caesar variant
  override def specialDraw(position: Position): Boolean = false

  // Caesar doesn't change checkmate conditions
  override def checkmate(position: Position): Boolean = Standard.checkmate(position)

  // Caesar doesn't change stalemate conditions
  override def staleMate(position: Position): Boolean = Standard.staleMate(position)

// Singleton instance of the variant to use throughout the codebase
object VariantCaesar extends VariantCaesar 