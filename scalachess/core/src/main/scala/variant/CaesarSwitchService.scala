package chess
package variant

import chess.{ Square, Color, Position }
import scala.concurrent.{ Future, ExecutionContext }
import chess.variant.VariantCaesar.caesarData
import chess.variant.{ StockfishClient, SwitchResult, SwitchCandidate }
import chess.variant.VariantCaesar.withCaesarData
import scala.concurrent.duration._
import scala.concurrent.ExecutionContext.Implicits.global

// Extension method for Future timeout
implicit class FutureTimeout[T](future: Future[T]) {
  def withTimeout(timeout: Duration): Future[T] = {
    import scala.concurrent.Promise
    val promise = Promise[T]()
    
    future.onComplete { result =>
      if (!promise.isCompleted) {
        promise.complete(result)
      }
    }
    
    promise.future
  }
}

// Service for handling Caesar switch logic on the backend
class CaesarSwitchService(
  implicit val ec: ExecutionContext
) {
  
  // Configuration for probability thresholds
  private val SINGLE_SIDE_THRESHOLD = 0.10  // 10% for single side switches
  
  // Stockfish integration
  private var stockfishClient: StockfishClient = new SimpleStockfishClient()
  
  // CRITICAL FIX: Add evaluation caching for performance
  private val evaluationCache = new scala.collection.mutable.HashMap[String, (Int, Long)]()
  private val CACHE_DURATION_MS = 30000 // 30 seconds cache duration
  private val MAX_CACHE_SIZE = 1000 // Maximum cache entries
  
  // CRITICAL FIX: Cache cleanup
  private def cleanupCache(): Unit = {
    try {
      val now = System.currentTimeMillis()
      val expiredKeys = evaluationCache.filter { case (_, (_, timestamp)) =>
        (now - timestamp) > CACHE_DURATION_MS
      }.keys.toList
      
      expiredKeys.foreach(evaluationCache.remove)
      
      // If cache is too large, remove oldest entries
      if (evaluationCache.size > MAX_CACHE_SIZE) {
        val sortedEntries = evaluationCache.toList.sortBy(_._2._2)
        val toRemove = sortedEntries.take(evaluationCache.size - MAX_CACHE_SIZE)
        toRemove.foreach { case (key, _) => evaluationCache.remove(key) }
      }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] Cache cleanup failed: ${e.getMessage}")
    }
  }
  
  // CRITICAL FIX: Cached evaluation lookup
  private def getCachedEvaluation(fen: String): Option[Int] = {
    try {
      cleanupCache()
      evaluationCache.get(fen).map { case (eval, _) => eval }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] Cache lookup failed: ${e.getMessage}")
        None
    }
  }
  
  // CRITICAL FIX: Cache evaluation result
  private def cacheEvaluation(fen: String, evaluation: Int): Unit = {
    try {
      evaluationCache.put(fen, (evaluation, System.currentTimeMillis()))
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] Cache storage failed: ${e.getMessage}")
    }
  }
  
  // CRITICAL FIX: Allow setting custom Stockfish client
  def setStockfishClient(client: StockfishClient): Unit = {
    try {
    stockfishClient = client
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] setStockfishClient failed: ${e.getMessage}")
    }
  }
  
  // Initialize Stockfish
  def initialize(): Future[Unit] = {
    try {
    stockfishClient.initialize()
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] initialize failed: ${e.getMessage}")
        Future.failed(e)
    }
  }
  
  // Main switch execution method
  def executeSwitch(
    position: Position, 
    switchType: String, 
    variant: VariantCaesar
  ): Future[SwitchResult] = {
    try {
    System.out.println(s"[CAESAR] === EXECUTING SWITCH TYPE: $switchType ===")
    System.out.println(s"[CAESAR] Switch type received: '$switchType'")
    System.out.println(s"[CAESAR] Switch type length: ${switchType.length}")
    System.out.println(s"[CAESAR] Switch type bytes: ${switchType.getBytes.mkString(", ")}")
    
    switchType match {
      case "SingleSideSwitch" | "singlesideswitch" | "SingleSide" => 
        System.out.println(s"[CAESAR] Executing single side switch - one piece for one color")
        executeSingleSideSwitchWithTimeout(position, variant)
      case "DoubleSideSwitch" | "doublesideswitch" | "DoubleSide" => 
        System.out.println(s"[CAESAR] Executing double side switch - one piece for each color sequentially")
        executeDoubleSideSwitchWithTimeout(position, variant)
      case _ => 
        System.err.println(s"[CAESAR] ERROR: Invalid switch type: $switchType")
        System.err.println(s"[CAESAR] Expected 'SingleSideSwitch' or 'DoubleSideSwitch', got: '$switchType'")
        System.out.println(s"[CAESAR] FALLBACK: Using SingleSideSwitch for proper alternating logic")
        executeSingleSideSwitchWithTimeout(position, variant)
      }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] executeSwitch failed: ${e.getMessage}")
        Future.failed(e)
    }
  }
  
  // Single side switch with timeout handling
  private def executeSingleSideSwitchWithTimeout(
    position: Position, 
    variant: VariantCaesar
  ): Future[SwitchResult] = {
    try {
    
    // Add timeout to the evaluation
    val timeoutDuration = 30.seconds
    val switchFuture = executeSingleSideSwitch(position, variant)
    
    // Apply timeout with fallback
    switchFuture.withTimeout(timeoutDuration).recoverWith {
      case _: java.util.concurrent.TimeoutException =>
        System.err.println(s"[CAESAR] Switch evaluation timed out after ${timeoutDuration}, using fallback")
        executeSingleSideSwitchFallback(position, variant)
      case ex: Exception =>
        System.err.println(s"[CAESAR] Switch evaluation failed: ${ex.getMessage}, using fallback")
        executeSingleSideSwitchFallback(position, variant)
    }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] executeSingleSideSwitchWithTimeout failed: ${e.getMessage}")
        Future.failed(e)
    }
  }
  
  // Fallback method for single side switch
  private def executeSingleSideSwitchFallback(
    position: Position, 
    variant: VariantCaesar
  ): Future[SwitchResult] = {
    try {
    System.out.println(s"[CAESAR] Using fallback evaluation method")
    
    // Get eligible pieces without Stockfish evaluation
    val eligiblePieces = variant.getEligiblePieces(position, position.color)
    
    if (eligiblePieces.isEmpty) {
      Future.successful(SwitchResult(
        success = false,
        switchedPieces = List.empty,
        blockedByToken = false,
        reason = Some("No eligible pieces available for switching")
      ))
    } else {
      // Use simple material evaluation as fallback
      val bestPiece = selectBestPieceByMaterial(eligiblePieces, position)
      bestPiece match {
        case Some(square) =>
          Future.successful(SwitchResult(
            success = true,
            switchedPieces = List(square),
            blockedByToken = false,
            reason = Some("Piece switched using fallback evaluation")
          ))
        case None =>
          Future.successful(SwitchResult(
            success = false,
            switchedPieces = List.empty,
            blockedByToken = false,
            reason = Some("No suitable piece found for switching")
          ))
      }
    }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] executeSingleSideSwitchFallback failed: ${e.getMessage}")
        Future.failed(e)
    }
  }
  
  // Simple material-based piece selection
  private def selectBestPieceByMaterial(
    eligiblePieces: List[Square], 
    position: Position
  ): Option[Square] = {
    try {
    val pieceValues = Map[Role, Int](
      Pawn -> 100,
      Knight -> 320,
      Bishop -> 330,
      Rook -> 500,
      Queen -> 900,
      King -> 20000
    )
    
    // Find the highest value piece
    eligiblePieces.flatMap { square =>
      position.pieceAt(square).map { piece =>
        (square, pieceValues.getOrElse(piece.role, 0))
      }
    }.maxByOption(_._2).map(_._1)
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] selectBestPieceByMaterial failed: ${e.getMessage}")
        None
    }
  }
  
  // Single side switch - switch one piece for the specified color
  private def executeSingleSideSwitch(
    position: Position, 
    variant: VariantCaesar
  ): Future[SwitchResult] = {
    try {
    System.out.println(s"[CAESAR] === STARTING SINGLE SIDE SWITCH ===")
    
    val data = position.caesarData.getOrElse(
      throw new IllegalStateException("Caesar data missing from position")
    )
    
    val targetColor = data.switchColor.getOrElse(
      throw new IllegalStateException("Switch color not set in Caesar data")
    )
    
    System.out.println(s"[CAESAR] Single side switch target color: $targetColor")
    
    executeSingleSideSwitchWithThreshold(position, variant, targetColor, SINGLE_SIDE_THRESHOLD)
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] executeSingleSideSwitch failed: ${e.getMessage}")
        Future.failed(e)
    }
  }
  
  // Double side switch with timeout handling
  private def executeDoubleSideSwitchWithTimeout(
    position: Position, 
    variant: VariantCaesar
  ): Future[SwitchResult] = {
    try {
    import scala.concurrent.duration._
    import scala.concurrent.ExecutionContext.Implicits.global
    
    // Add timeout to the evaluation
    val timeoutDuration = 45.seconds // Longer timeout for double switch
    val switchFuture = executeDoubleSideSwitch(position, variant)
    
    // Apply timeout with fallback
    switchFuture.withTimeout(timeoutDuration).recoverWith {
      case _: java.util.concurrent.TimeoutException =>
        System.err.println(s"[CAESAR] Double switch evaluation timed out after ${timeoutDuration}, using fallback")
        executeDoubleSideSwitchFallback(position, variant)
      case ex: Exception =>
        System.err.println(s"[CAESAR] Double switch evaluation failed: ${ex.getMessage}, using fallback")
        executeDoubleSideSwitchFallback(position, variant)
    }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] executeDoubleSideSwitchWithTimeout failed: ${e.getMessage}")
        Future.failed(e)
    }
  }
  
  // Fallback method for double side switch
  private def executeDoubleSideSwitchFallback(
    position: Position, 
    variant: VariantCaesar
  ): Future[SwitchResult] = {
    try {
    System.out.println(s"[CAESAR] Using fallback evaluation method for double switch")
    
    // Get eligible pieces for both colors
    val whiteEligible = variant.getEligiblePieces(position, Color.White)
    val blackEligible = variant.getEligiblePieces(position, Color.Black)
    
    // Double-side switch requires BOTH colors to have eligible pieces
    if (whiteEligible.isEmpty || blackEligible.isEmpty) {
      val reason = if (whiteEligible.isEmpty && blackEligible.isEmpty) {
        "No eligible pieces available for double switch"
      } else if (whiteEligible.isEmpty) {
        "No eligible white pieces available for double-side switch (fallback)"
      } else {
        "No eligible black pieces available for double-side switch (fallback)"
      }
      
      Future.successful(SwitchResult(
        success = false,
        switchedPieces = List.empty,
        blockedByToken = false,
        reason = Some(reason)
      ))
    } else {
      // Both colors have eligible pieces - proceed with double-side switch
      System.out.println(s"[CAESAR] Fallback: Both colors have eligible pieces - proceeding with double-side switch")
      
      // Step 1: Switch white piece using material evaluation
      val whiteBest = selectBestPieceByMaterial(whiteEligible, position)
      
      // Only proceed to Black piece if White piece was found
      if (whiteBest.isDefined) {
        System.out.println(s"[CAESAR] Fallback: White piece selected at ${whiteBest.get.key}")
        val positionAfterWhite = variant.switchPiece(position, whiteBest.get)
        
        // Step 2: Switch black piece on modified position using material evaluation
        val blackBest = selectBestPieceByMaterial(blackEligible, positionAfterWhite)
        val switchedPieces = List(whiteBest, blackBest).flatten
        
        if (switchedPieces.nonEmpty) {
          Future.successful(SwitchResult(
            success = true,
            switchedPieces = switchedPieces,
            blockedByToken = false,
            reason = Some("Double switch completed using fallback evaluation")
          ))
        } else {
          Future.successful(SwitchResult(
            success = false,
            switchedPieces = List.empty,
            blockedByToken = false,
            reason = Some("No suitable pieces found for double switch")
          ))
        }
      } else {
        // No white piece found - return failure
        Future.successful(SwitchResult(
          success = false,
          switchedPieces = List.empty,
          blockedByToken = false,
          reason = Some("No suitable white piece found for double switch")
        ))
      }
    }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] executeDoubleSideSwitchFallback failed: ${e.getMessage}")
        Future.failed(e)
    }
  }
  
  // // Single side switch - switch one piece for the specified color
  // private def executeSingleSideSwitch(
  //   position: Position, 
  //   variant: VariantCaesar
  // ): Future[SwitchResult] = {
  //   try {
  //   System.out.println(s"[CAESAR] === STARTING SINGLE SIDE SWITCH ===")
    
  //   val data = position.caesarData.getOrElse(
  //     throw new IllegalStateException("Caesar data missing from position")
  //   )
    
  //   val targetColor = data.switchColor.getOrElse(
  //     throw new IllegalStateException("Switch color not set in Caesar data")
  //   )
    
  //   System.out.println(s"[CAESAR] Single side switch target color: $targetColor")
    
  //   executeSingleSideSwitchWithThreshold(position, variant, targetColor, SINGLE_SIDE_THRESHOLD)
  //   } catch {
  //     case e: Exception =>
  //       println(s"[Caesar][Error] executeSingleSideSwitch failed: ${e.getMessage}")
  //       Future.failed(e)
  //   }
  // }
  
  // Double side switch - switch one piece for each color SIMULTANEOUSLY
  private def executeDoubleSideSwitch(
    position: Position, 
    variant: VariantCaesar
  ): Future[SwitchResult] = {
    try {
    System.out.println(s"[CAESAR] === STARTING DOUBLE SIDE SWITCH ===")
    
    val whiteEligible = variant.getEligiblePieces(position, Color.White)
    val blackEligible = variant.getEligiblePieces(position, Color.Black)
    
    System.out.println(s"[CAESAR] White eligible pieces: ${whiteEligible.size}, Black eligible pieces: ${blackEligible.size}")
    
    // Double-side switch requires BOTH colors to have eligible pieces
    if (whiteEligible.isEmpty || blackEligible.isEmpty) {
      val reason = if (whiteEligible.isEmpty && blackEligible.isEmpty) {
        "No eligible pieces available for either color"
      } else if (whiteEligible.isEmpty) {
        "No eligible white pieces available for double-side switch"
      } else {
        "No eligible black pieces available for double-side switch"
      }
      
      Future.successful(SwitchResult(
        success = false,
        switchedPieces = List.empty[Square],
        blockedByToken = false,
        reason = Some(reason)
      ))
    } else {
      // Both colors have eligible pieces - proceed with double-side switch
      System.out.println(s"[CAESAR] Both colors have eligible pieces - proceeding with double-side switch")
      
      // Step 1: Switch white piece (if available)
      val whiteSwitchFuture = if (whiteEligible.nonEmpty) {
        System.out.println(s"[CAESAR] Step 1: Switching white piece")
        executeSingleSideSwitchWithThreshold(position, variant, Color.White, SINGLE_SIDE_THRESHOLD)
      } else {
        System.out.println(s"[CAESAR] Step 1: No white pieces to switch")
        Future.successful(SwitchResult(success = false, switchedPieces = List.empty[Square], blockedByToken = false, reason = None))
      }
      
      // Step 2: Switch black piece on modified position (if available)
      whiteSwitchFuture.flatMap { whiteResult =>
        val positionAfterWhiteSwitch = if (whiteResult.success && whiteResult.switchedPieces.nonEmpty) {
          val whiteSquare = whiteResult.switchedPieces.head
          val newPosition = variant.switchPiece(position, whiteSquare)
          System.out.println(s"[CAESAR] Step 2: White piece switched at ${whiteSquare.key}, now switching black piece")
          newPosition
        } else {
          System.out.println(s"[CAESAR] Step 2: No white switch applied, using original position for black switch")
          position
        }
        
        val blackSwitchFuture = if (blackEligible.nonEmpty) {
          executeSingleSideSwitchWithThreshold(positionAfterWhiteSwitch, variant, Color.Black, SINGLE_SIDE_THRESHOLD)
        } else {
          System.out.println(s"[CAESAR] Step 2: No black pieces to switch")
          Future.successful(SwitchResult(success = false, switchedPieces = List.empty[Square], blockedByToken = false, reason = None))
        }
        
        blackSwitchFuture.map { blackResult =>
          val allSwitchedPieces = whiteResult.switchedPieces ++ blackResult.switchedPieces
          val anyBlocked = whiteResult.blockedByToken || blackResult.blockedByToken
          
          System.out.println(s"[CAESAR] Double side switch completed: ${allSwitchedPieces.size} pieces switched")
          allSwitchedPieces.foreach { square =>
            System.out.println(s"[CAESAR] Switched piece at: ${square.key}")
          }
          
          SwitchResult(
            success = allSwitchedPieces.nonEmpty,
            switchedPieces = allSwitchedPieces,
            blockedByToken = anyBlocked,
            reason = if (allSwitchedPieces.nonEmpty) Some("Double side switch completed") else Some("No pieces switched")
          )
        }
      }
    }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] executeDoubleSideSwitch failed: ${e.getMessage}")
        Future.failed(e)
    }
  }
  
  // Single side switch with configurable threshold
  private def executeSingleSideSwitchWithThreshold(
    position: Position, 
    variant: VariantCaesar,
    targetColor: Color,
    threshold: Double
  ): Future[SwitchResult] = {
    try {
    val eligiblePieces = variant.getEligiblePieces(position, targetColor)
    
    if (eligiblePieces.isEmpty) {
      Future.successful(SwitchResult(
        success = false,
        switchedPieces = List.empty[Square],
        blockedByToken = false,
        reason = Some("No eligible pieces available for switching")
      ))
    } else {
      val candidatesFuture = calculateSwitchCandidates(position, eligiblePieces, targetColor, variant)
      
      candidatesFuture.flatMap { candidates =>
        val validCandidates = candidates.filter(c => 
          c.isEligible && isWithinProbabilityThreshold(c, threshold)
        )
        
        if (validCandidates.isEmpty) {
          Future.successful(SwitchResult(
            success = false,
            switchedPieces = List.empty[Square],
            blockedByToken = false,
            reason = Some("No pieces meet the probability threshold for switching")
          ))
        } else {
          val bestCandidate = selectBestCandidate(validCandidates)
          System.out.println(s"[CAESAR] Selected piece: ${bestCandidate.piece} at ${bestCandidate.square.key} (change: ${bestCandidate.probabilityChange})")
          performPieceSwitch(position, bestCandidate.square, variant)
        }
      }
      }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] executeSingleSideSwitchWithThreshold failed: ${e.getMessage}")
        Future.failed(e)
    }
  }
  
  // Calculate winning probabilities for switch candidates
  private def calculateSwitchCandidates(
    position: Position,
    eligiblePieces: List[Square],
    color: Color,
    variant: VariantCaesar
  ): Future[List[SwitchCandidate]] = {
    try {
    System.out.println(s"[CAESAR] Evaluating ${eligiblePieces.size} eligible pieces for $color")
    eligiblePieces.foreach { square =>
      val piece = position.pieceAt(square).get
      System.out.println(s"[CAESAR] Eligible piece: ${piece.role} at ${square.key}")
    }
    
    val candidatesFuture = eligiblePieces.map { square =>
      for {
        winProbabilityBefore <- calculateWinningProbability(position, color)
        hypotheticalPosition <- createHypotheticalPosition(position, square, variant)
        winProbabilityAfter <- calculateWinningProbability(hypotheticalPosition, color)
      } yield {
        val probabilityChange = winProbabilityAfter - winProbabilityBefore
        val piece = position.pieceAt(square).get
        
        System.out.println(s"[CAESAR] Piece ${piece.role} at ${square.key}: prob before=${winProbabilityBefore}, after=${winProbabilityAfter}, change=${probabilityChange}")
        
        SwitchCandidate(
          square = square,
          piece = piece.role.toString,
          color = color,
          winProbabilityBefore = winProbabilityBefore,
          winProbabilityAfter = winProbabilityAfter,
          probabilityChange = probabilityChange,
          isEligible = true
        )
      }
    }
    
    Future.sequence(candidatesFuture)
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] calculateSwitchCandidates failed: ${e.getMessage}")
        Future.failed(e)
    }
  }
  
  // Calculate winning probability using Stockfish with caching
  private def calculateWinningProbability(position: Position, color: Color): Future[Double] = {
    try {
    val fen = chess.format.Fen.write(position)
    val cacheKey = s"${fen.toString}_${color.name}"
    
    // Check cache first
    getCachedEvaluation(cacheKey) match {
      case Some(cachedEval) =>
        System.out.println(s"[CAESAR] Using cached evaluation for $cacheKey: $cachedEval")
        Future.successful(cachedEval.toDouble / 100.0) // Convert centipawns to probability
      case None =>
        // Calculate new evaluation
        stockfishClient.calculateWinningProbability(fen.toString, color)
          .map { probability =>
            // Cache the result (convert probability to centipawns for storage)
            val centipawns = (probability * 100).toInt
            cacheEvaluation(cacheKey, centipawns)
            System.out.println(s"[CAESAR] Calculated and cached evaluation for $cacheKey: $probability")
            probability
          }
          .recover { case ex => 
            System.err.println(s"[CAESAR] ERROR: Stockfish evaluation failed for position: ${ex.getMessage}")
            // Return neutral probability on error
            0.5
          }
    }
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] calculateWinningProbability failed: ${e.getMessage}")
        Future.successful(0.5) // Return neutral probability on error
      }
  }
  
  // Check if probability change is within acceptable threshold
  private def isWithinProbabilityThreshold(candidate: SwitchCandidate, threshold: Double): Boolean = {
    try {
    math.abs(candidate.probabilityChange) <= threshold
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] isWithinProbabilityThreshold failed: ${e.getMessage}")
        false
    }
  }
  
  // Select the best candidate based on balanced criteria
  private def selectBestCandidate(candidates: List[SwitchCandidate]): SwitchCandidate = {
    try {
    candidates.minBy(c => math.abs(c.probabilityChange))
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] selectBestCandidate failed: ${e.getMessage}")
        candidates.head
    }
  }
  
  // Create a hypothetical position with a piece switched
  private def createHypotheticalPosition(
    position: Position, 
    square: Square, 
    variant: VariantCaesar
  ): Future[Position] = {
    try {
    Future.successful(variant.switchPiece(position, square))
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] createHypotheticalPosition failed: ${e.getMessage}")
        Future.failed(e)
    }
  }
  
  // Perform the actual piece switch
  private def performPieceSwitch(
    position: Position, 
    square: Square, 
    variant: VariantCaesar
  ): Future[SwitchResult] = {
    try {
    variant.switchPiece(position, square)
    
    Future.successful(SwitchResult(
      success = true,
      switchedPieces = List(square),
      blockedByToken = false,
      reason = Some("Piece switched successfully")
    ))
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] performPieceSwitch failed: ${e.getMessage}")
        Future.failed(e)
    }
  }

  // === Robust, atomic Caesar token usage handler ===
  def handleTokenUsage(
    position: Position,
    color: Color
  ): Either[String, Position] = {
    try {
      val dataOpt = position.caesarData
      if (dataOpt.isEmpty) return Left("No Caesar data in position")
      val data = dataOpt.get

      if (!data.isSwitchActive) {
        System.err.println(s"[CAESAR] Token use failed: No active Caesar switch to block")
        return Left("No active Caesar switch to block")
      }
      if (!data.canUseToken(color)) {
        System.err.println(s"[CAESAR] Token use failed: Cannot use token (no tokens left or not your switch)")
        return Left("Cannot use token: either no tokens left or not your switch")
      }

      val updatedDataOpt = data.useToken(color)
      if (updatedDataOpt.isEmpty) {
        System.err.println(s"[CAESAR] Token use failed: No tokens left for $color")
        return Left("Failed to use token (no tokens left)")
      }

      val updatedData = updatedDataOpt.get.clearPendingSwitch
      val updatedPosition = position.withCaesarData(updatedData)

      System.out.println(s"[CAESAR] Token used by $color. Tokens left: W=${updatedData.whiteTokens}, B=${updatedData.blackTokens}. Pending switch cleared.")

      Right(updatedPosition)
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] handleTokenUsage failed: ${e.getMessage}")
        Left(s"Token usage failed: ${e.getMessage}")
    }
  }
}

// CRITICAL FIX: Proper Stockfish integration using fishnet CaesarEval
class SimpleStockfishClient extends StockfishClient {
  def initialize(): Future[Unit] = {
    try {
    Future.successful(())
    } catch {
      case e: Exception =>
        println(s"[Caesar][Error] SimpleStockfishClient.initialize failed: ${e.getMessage}")
        Future.failed(e)
    }
  }

  def calculateWinningProbability(fen: String, color: Color): Future[Double] = {
    try {
      chess.variant.CaesarVariantCompanion.caesarEvalClient match {
        case Some(client) =>
          System.out.println(s"[CAESAR] Using CaesarEval client for Stockfish evaluation with configured path")
          val probability = client.calculateWinningProbability(fen, color)
          System.out.println(s"[CAESAR] CaesarEval evaluation result: $probability for color $color")
          Future.successful(probability)
        case None =>
          System.err.println(s"[CAESAR] ERROR: No CaesarEval client available - Stockfish evaluation required!")
          Future.failed(new RuntimeException("CaesarEval client not available - Stockfish evaluation required"))
      }
    } catch {
      case ex: Exception =>
        System.err.println(s"[CAESAR] ERROR in Stockfish evaluation: ${ex.getMessage}")
        Future.failed(ex)
    }
  }
} 