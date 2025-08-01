package chess.variant

import chess.{ Square, Color, Ply }
import java.util.concurrent.atomic.AtomicReference

object CaesarVariantCompanion {
  // Thread-safe global state using AtomicReference
  private val caesarEvalClientRef = new AtomicReference[Option[CaesarEvalClient]](None)
  
  // Thread-safe accessors
  def caesarEvalClient: Option[CaesarEvalClient] = {
    try {
      caesarEvalClientRef.get()
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] caesarEvalClient getter failed: ${e.getMessage}")
        None
    }
  }
  
  def setCaesarEvalClient(client: Option[CaesarEvalClient]): Unit = {
    try {
    caesarEvalClientRef.set(client)
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] setCaesarEvalClient failed: ${e.getMessage}")
    }
  }
  
  // Data specific to Caesar variant to store game state
  sealed trait SwitchSubType
  case object SingleSideSwitch extends SwitchSubType
  case object DoubleSideSwitch extends SwitchSubType

  case class CaesarData(
    switchMode: SwitchMode = MoveBasedSwitch,
    lastSwitchPly: Option[Ply] = None,
    lastSwitchTime: Option[Long] = None,
    switchColor: Option[Color] = None,
    blackTokens: Int = 3,
    whiteTokens: Int = 3,
    switchedPieces: Set[Square] = Set.empty[Square],
    playerInitiatedUsed: Set[Color] = Set.empty[Color],
    pendingSwitch: Option[(Square, Long, Color)] = None,
    whiteTokenClickedOrder: List[Int] = List(0, 0, 0),
    blackTokenClickedOrder: List[Int] = List(0, 0, 0),
    tokenClickOrder: Int = 0,
    switchSubType: SwitchSubType = SingleSideSwitch
  ) {
    // Helper methods for token operations
    def hasTokens(color: Color): Boolean = {
      try {
        color match {
      case Color.White => whiteTokens > 0
      case Color.Black => blackTokens > 0
    }
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] hasTokens failed: ${e.getMessage}")
          false
      }
    }

    def remainingTokens(color: Color): Int = {
      try {
        color match {
      case Color.White => whiteTokens
      case Color.Black => blackTokens
        }
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] remainingTokens failed: ${e.getMessage}")
          0
      }
    }

    def useToken(color: Color): Option[CaesarData] = {
      try {
      if (!hasTokens(color)) None
      else {
        val nextClickOrder = tokenClickOrder + 1
        // 
        val updated = color match {
          case Color.White => 
            val availableIndex = whiteTokenClickedOrder.indexOf(0)
            if (availableIndex >= 0) {
              val newWhiteOrder = whiteTokenClickedOrder.updated(availableIndex, nextClickOrder)
              copy(
                whiteTokens = whiteTokens - 1,
                whiteTokenClickedOrder = newWhiteOrder,
                tokenClickOrder = nextClickOrder
              )
            } else {
              copy(whiteTokens = whiteTokens - 1, tokenClickOrder = nextClickOrder)
            }
          case Color.Black => 
            val availableIndex = blackTokenClickedOrder.indexOf(0)
            if (availableIndex >= 0) {
              val newBlackOrder = blackTokenClickedOrder.updated(availableIndex, nextClickOrder)
              copy(
                blackTokens = blackTokens - 1,
                blackTokenClickedOrder = newBlackOrder,
                tokenClickOrder = nextClickOrder
              )
            } else {
              copy(blackTokens = blackTokens - 1, tokenClickOrder = nextClickOrder)
            }
        }
        Some(updated)
        }
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] useToken failed: ${e.getMessage}")
          None
      }
    }

    def canUseToken(color: Color): Boolean = {
      try {
      hasTokens(color) && pendingSwitch.exists { case (_, _, pieceColor) => 
        pieceColor == color 
      }
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] canUseToken failed: ${e.getMessage}")
          false
      }
    }

    def isSwitchActive: Boolean = {
      try {
        pendingSwitch.isDefined
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] isSwitchActive failed: ${e.getMessage}")
          false
      }
    }

    def getActiveSwitchInfo: Option[(Square, Color, Int)] = {
      try {
        pendingSwitch.map { 
      case (square, expiryTime, color) => 
        val remainingSeconds = math.max(0, (expiryTime - System.currentTimeMillis()) / 1000).toInt
        (square, color, remainingSeconds)
    }
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] getActiveSwitchInfo failed: ${e.getMessage}")
          None
      }
    }

    def clearPendingSwitch: CaesarData = {
      try {
        copy(pendingSwitch = None)
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] clearPendingSwitch failed: ${e.getMessage}")
          this
      }
    }

    def clearPendingSwitchWithUpdate(ply: Ply): CaesarData = {
      try {
      copy(
        pendingSwitch = None,
        lastSwitchPly = Some(ply),
        lastSwitchTime = Some(System.currentTimeMillis())
      )
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] clearPendingSwitchWithUpdate failed: ${e.getMessage}")
          this
      }
    }

    // CRITICAL FIX: Method to handle failed switch attempts
    def handleFailedSwitch(ply: Ply): CaesarData = {
      try {
      copy(
        pendingSwitch = None,
        lastSwitchPly = Some(ply),
          lastSwitchTime = Some(System.currentTimeMillis())
        )
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] handleFailedSwitch failed: ${e.getMessage}")
          this
      }
    }

    def addSwitchedPiece(square: Square): CaesarData = {
      try {
      copy(switchedPieces = switchedPieces + square)
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] addSwitchedPiece failed: ${e.getMessage}")
          this
      }
    }

    def hasPieceSwitched(square: Square): Boolean = {
      try {
      switchedPieces.contains(square)
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] hasPieceSwitched failed: ${e.getMessage}")
          false
      }
    }

    def markPlayerInitiated(color: Color): CaesarData = {
      try {
      copy(playerInitiatedUsed = playerInitiatedUsed + color)
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] markPlayerInitiated failed: ${e.getMessage}")
          this
      }
    }

    def hasPlayerInitiated(color: Color): Boolean = {
      try {
      playerInitiatedUsed.contains(color)
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] hasPlayerInitiated failed: ${e.getMessage}")
          false
      }
    }
  }

  // Companion object for CaesarData
  object CaesarData {
    def apply(
      switchMode: SwitchMode = MoveBasedSwitch,
      lastSwitchPly: Option[Ply] = None,
      lastSwitchTime: Option[Long] = None,
      switchColor: Option[Color] = None,
      blackTokens: Int = 3,
      whiteTokens: Int = 3,
      switchedPieces: Set[Square] = Set.empty[Square],
      playerInitiatedUsed: Set[Color] = Set.empty[Color],
      pendingSwitch: Option[(Square, Long, Color)] = None,
      whiteTokenClickedOrder: List[Int] = List(0, 0, 0),
      blackTokenClickedOrder: List[Int] = List(0, 0, 0),
      tokenClickOrder: Int = 0,
      switchSubType: SwitchSubType = SingleSideSwitch 
    ): CaesarData = {
      try {
      // Validate token counts and pending switch here
      val (validWhiteTokens, validBlackTokens) = (whiteTokens.max(0).min(3), blackTokens.max(0).min(3))
      val validPendingSwitch = pendingSwitch.filter { case (_, timestamp, _) => 
        timestamp > System.currentTimeMillis() 
      }
      new CaesarData(
        switchMode,
        lastSwitchPly,
        lastSwitchTime,
        switchColor,
        validBlackTokens,
        validWhiteTokens,
        switchedPieces,
        playerInitiatedUsed,
        validPendingSwitch,
        whiteTokenClickedOrder,
        blackTokenClickedOrder,
        tokenClickOrder,
        switchSubType
      )
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] CaesarData.apply failed: ${e.getMessage}")
          new CaesarData()
      }
    }

    def initial(mode: SwitchMode = MoveBasedSwitch, switchSubType: SwitchSubType = SingleSideSwitch): CaesarData = {
      try {
      apply(switchMode = mode, switchSubType = switchSubType, switchColor = Some(Color.Black))
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] CaesarData.initial failed: ${e.getMessage}")
          new CaesarData()
      }
    }

    def withPendingSwitch(
      data: CaesarData,
      square: Square,
      durationSeconds: Int,
      pieceColor: Color
    ): CaesarData = {
      try {
      val expiryTime = System.currentTimeMillis() + (durationSeconds * 1000)
      data.copy(
        pendingSwitch = Some((square, expiryTime, pieceColor))
      )
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] withPendingSwitch failed: ${e.getMessage}")
          data
      }
    }

    def withSwitchColor(data: CaesarData, color: Color): CaesarData = {
      try {
      data.copy(switchColor = Some(color))
      } catch {
        case e: Exception =>
          println(s"[Caesar][Error] withSwitchColor failed: ${e.getMessage}")
          data
      }
    }
  }

  sealed trait SwitchMode
  case object MoveBasedSwitch extends SwitchMode   // First at move 10, then every 5 moves
  case object TimeBasedSwitch extends SwitchMode   // Every 15 seconds
  case object PlayerInitiated extends SwitchMode   // Once per game per player
  case object RandomBasedSwitch extends SwitchMode // Random timing
  
  // Interface for the CaesarEval implementation in lila-fishnet
  trait CaesarEvalClient {
    // Get the current game ID from context
    def getCurrentGameId: String
    
    // Check if a switch would be within the win probability threshold
    def isWithinThreshold(gameId: String, fen: String, square: Square, color: Color): Boolean
    
    // New: subcategory-aware evaluation
    def isWithinThresholdSubType(gameId: String, fen: String, squares: List[Square], colors: List[Color], switchSubType: String): Boolean
    
    // CRITICAL FIX: Direct evaluation method for SimpleStockfishClient
    def calculateWinningProbability(fen: String, color: Color): Double
  }
  
  // Game ID type to match lila-fishnet
  opaque type GameId = String
  object GameId {
    def apply(value: String): GameId = value
    extension (id: GameId) def value: String = id
  }

  // Modular helper to alternate switchColor after a switch
  def withNextSwitchColor(data: CaesarData, justSwitchedColor: Color): CaesarData = {
    try {
    data.copy(
      pendingSwitch = None,
      switchColor = Some(!justSwitchedColor)
    )
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] withNextSwitchColor failed: ${e.getMessage}")
        data
    }
  }
} 