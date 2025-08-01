import { VNode, h } from 'snabbdom';
import { Api } from 'chessground/api';
import { Color, Key } from 'chessground/types';
import RoundController from '../../ctrl';
import { CaesarData } from './types';
import { CaesarStateManager } from './state';
import { CaesarWebSocketHandler } from './websocket';
import { CaesarUIRenderer } from './ui';
import { pubsub } from 'lib/pubsub';

export class CaesarPlugin {
  private ctrl: RoundController;
  private chessground: Api | undefined;
  private stateManager: CaesarStateManager;
  private webSocketHandler: CaesarWebSocketHandler;
  private uiRenderer: CaesarUIRenderer;
  private countdownInterval: number | undefined;
  // Removed calculationTimeoutId - no longer using client-side timeouts
  private movementProtectionSetup: boolean = false;
  private calculationPopup: HTMLElement | null = null;
  private originalSetFunction: ((config: any) => void) | null = null;
  private movementProtectionEnabled: boolean = true;

  constructor(ctrl: RoundController, send: (type: string, data: any) => void) {
    try {
      this.ctrl = ctrl;
      
      // Add WebSocket connection logging for Caesar debugging
      pubsub.on('socket.open', () => {
        console.log('[Caesar][WebSocket] Connection opened');
      });
      pubsub.on('socket.close', (e: any) => {
        console.warn('[Caesar][WebSocket] Connection closed:', e);
      });
      pubsub.on('socket.lag', (lag: number) => {
        console.log('[Caesar][WebSocket] Current lag:', lag);
      });
      
      // Initialize state manager with game data
      const initialData = this.getInitialData();
      this.stateManager = new CaesarStateManager(initialData);
      
      // Initialize WebSocket handler
      this.webSocketHandler = new CaesarWebSocketHandler(send, this.stateManager, this.ctrl.data.game.id, this.ctrl);
      
      // Initialize UI renderer
      this.uiRenderer = new CaesarUIRenderer(this.stateManager);
      
      // Connect UI callbacks to websocket handler
      this.uiRenderer.setTokenClickCallback((color, index) => {
        // console.log('[Caesar] CENTRALIZED TOKEN CLICK HANDLER', { color, index });
        try {
          const playerColor = (window as any).lichess?.data?.player?.color || 'white';
          const switchState = this.stateManager.getSwitchState();
          const usedTokens = this.stateManager.getTokens(color).map(t => t.clickOrder || 0);
          const isMyTokens = color === playerColor;
          const switchType = this.stateManager.getData().switchSubType || 'SingleSideSwitch';
          // console.log('[Caesar] Token click callback', { color, index, playerColor, switchState, usedTokens, isMyTokens, switchType });
          if (!this.uiRenderer.isTokenClickable(
            index,
            color,
            switchState.pieceColorBeingSwitched,
            switchState.active,
            switchState.countdown,
            usedTokens,
            isMyTokens,
            switchType
          )) return;
          // Only send backend message to prevent the switch; do not update UI or state here
          if (!this.stateManager.isCountdownActive()) {
            // console.warn('[Caesar] Tried to use token when countdown not active');
            return;
          }
          // console.log('[Caesar] Sending token usage to backend', { color, index });
          this.webSocketHandler.sendTokenUsage(color, index);
          this.uiRenderer.disableTokenButton(color, index); // Disable after send
          // console.log('[Caesar] Token usage sent to backend', { color, index });
        } catch (e) {
          console.error('[Caesarv][Error] Token click callback failed:', e);
        }
      });
      
      this.uiRenderer.setInitiateSwitchCallback((color) => {
        try {
          this.webSocketHandler.sendInitiateSwitch(color);
        } catch (e) {
          console.error('[Caesarv][Error] Initiate switch callback failed:', e);
        }
      });
      
      // console.log('[Caesar] Plugin initialized with data:', initialData);
    } catch (e) {
      console.error('[Caesarv][Error] CaesarPlugin constructor failed:', e);
    }
  }

  // Initialize chessground when it becomes available
  public initializeChessground(chessground: Api): void {
    try {
      this.chessground = chessground;
      this.setupMovementProtection();
      // console.log('[Caesar] Chessground initialized');
    } catch (e) {
      console.error('[Caesarv][Error] initializeChessground failed:', e);
    }
  }

  private getInitialData(): CaesarData {
    try {
      const gameData = (this.ctrl.data.game as any).caesarData;
      const fallbackData = this.ctrl.data.caesarData;
      
      return gameData || fallbackData || {
        mode: 'timeBasedSwitch',
        whiteTokens: 3,
        blackTokens: 3,
        whiteTokenClickedOrder: [0, 0, 0],
        blackTokenClickedOrder: [0, 0, 0],
        tokenClickOrder: 0,
        playerInitiatedUsed: [],
        switchSubType: 'DoubleSideSwitch'
      };
    } catch (e) {
      console.error('[Caesarv][Error] getInitialData failed:', e);
      return {
        mode: 'timeBasedSwitch',
        whiteTokens: 3,
        blackTokens: 3,
        whiteTokenClickedOrder: [0, 0, 0],
        blackTokenClickedOrder: [0, 0, 0],
        tokenClickOrder: 0,
        playerInitiatedUsed: [],
        switchSubType: 'DoubleSideSwitch'
      };
    }
  }

  private setupMovementProtection(): void {
    try {
      if (!this.chessground || this.movementProtectionSetup) {
        return;
      }
      
      this.originalSetFunction = this.chessground.set.bind(this.chessground);
      this.chessground.set = (config: any) => {
        try {
          if (!this.movementProtectionEnabled) {
            return this.originalSetFunction!(config);
          }
          
          const movementState = this.stateManager.getMovementState();
          if (movementState.locked && config.movable) {
            // console.log('[Caesar] Blocking movement re-enabling during Caesar event');
            config = {
              ...config,
              movable: {
                color: undefined,
                dests: new Map(),
                free: false
              }
            };
          }
          return this.originalSetFunction!(config);
        } catch (e) {
          console.error('[Caesarv][Error] Movement protection set function failed:', e);
          return this.originalSetFunction!(config);
        }
      };
      this.movementProtectionSetup = true;
      // console.log('[Caesar] Movement protection setup complete');
    } catch (error) {
      console.error('[Caesarv][Error] Error setting up movement protection:', error);
    }
  }

  // Main message handler
  onMessage(data: any): void {
    try {
      console.log('[Caesarv] === PLUGIN onMessage CALLED ===');
      console.log('[Caesarv] Received message data:', JSON.stringify(data, null, 2));
      
      // CRITICAL FIX: Validate state before processing
      if (data && data.d && typeof data.d === 'object') {
        const isValid = this.stateManager.validateState(data.d);
        if (!isValid) {
          console.warn('[Caesarv] State validation failed, synchronizing with backend');
          this.stateManager.synchronizeWithBackend(data.d);
        }
      }
      
      const event = this.webSocketHandler.handleMessage(data);
      console.log('[Caesarv] WebSocket handler returned event:', event);
      
      if (event) {
        console.log('[Caesarv] Processing event via webSocketHandler...');
        this.webSocketHandler.processEvent(event);
        console.log('[Caesarv] Processing event via plugin handleEvent...');
        this.handleEvent(event);
        console.log('[Caesarv] Event processing complete');
      } else {
        console.warn('[Caesarv] WebSocket handler returned null event');
      }
    } catch (e) {
      console.error('[Caesar][Error] onMessage failed:', e);
    }
  }

  // Handle specific events
  private handleEvent(event: any): void {
    try {
      console.log('[Caesarv] === PLUGIN handleEvent CALLED ===');
      console.log('[Caesarv] Event type:', event.type);
      console.log('[Caesarv] Event data:', JSON.stringify(event.data, null, 2));
      
      switch (event.type) {
        case 'preCaesarState':
          console.log('[Caesarv] Handling preCaesarState...');
          this.handlePreCaesarState(event.data);
          break;
        case 'caesar_event_start':
          console.log('[Caesarv] Handling caesar_event_start...');
          this.handleEventStart(event.data);
          break;
        case 'caesar_event_countdown':
          console.log('[Caesarv] Handling caesar_event_countdown...');
          this.handleEventCountdown(event.data);
          break;
        case 'caesarPieceSwitched':
          console.log('[Caesarv] Handling caesarPieceSwitched...');
          this.handlePieceSwitched(event.data);
          break;
        case 'caesarSwitchBlocked':
          console.log('[Caesarv] === HANDLING caesarSwitchBlocked ===');
          console.log('[Caesarv] Event data:', JSON.stringify(event.data, null, 2));
          this.handleSwitchBlocked(event.data);
          console.log('[Caesarv] === caesarSwitchBlocked HANDLING COMPLETE ===');
          break;
        case 'caesarTokens':
          console.log('[Caesarv] Handling caesarTokens...');
          this.handleTokensUpdate(event.data);
          break;
        case 'caesarCountdownStarted':
          console.log('[Caesarv] Handling caesarCountdownStarted...');
          this.handleCountdownStarted(event.data);
          break;
        case 'caesarTokenUsed': {
          console.log('[Caesarv] Handling caesarTokenUsed...');
          try {
            const { color, index } = event.data;
            this.stateManager.useToken(color, index);
            this.animateTokenUse(color, index);
            this.ctrl.redraw();
          } catch (e) {
            console.error('[Caesar][Error] caesarTokenUsed handler failed:', e);
          }
          break;
        }
        case 'caesarNoSwitchAvailable':
          console.log('[Caesarv] === HANDLING caesarNoSwitchAvailable ===');
          this.handleNoSwitchAvailable(event.data);
          console.log('[Caesarv] === caesarNoSwitchAvailable HANDLING COMPLETE ===');
          break;
        default:
          console.warn('[Caesarv] Unknown event type in handleEvent:', event.type);
      }
    } catch (e) {
      console.error('[Caesar][Error] handleEvent failed:', e);
    }
  }

  // CRITICAL FIX: Handle Pre-Caesar state event
  private handlePreCaesarState(data: any): void {
    try {
      // console.log('[Caesar] === PRE-CAESAR STATE RECEIVED ===');
      // console.log('[Caesar] Pre-Caesar data:', data);
      // console.log('[Caesar] Current switch state before processing:', this.stateManager.getSwitchState());
      
      // CRITICAL FIX: Check if we're already in a Caesar state
      const currentState = this.stateManager.getSwitchState();
      if (currentState.active) {
        // console.log('[Caesar] Already in Caesar state, clearing first');
        this.clearSwitchState();
        // console.log('[Caesar] State cleared, new state:', this.stateManager.getSwitchState());
      }
      
      // Immediately freeze movement and show popup
      this.disableMovement();
      // console.log('[Caesar] Movement disabled');
      
      // Update state to show that Caesar calculation is in progress
      this.stateManager.updateSwitchState({
        active: true,
        switchColor: data.switchColor,
        pieceColorBeingSwitched: data.switchColor,
        countdown: 0 // Will be updated when countdown starts
      });
       console.log('[Caesar] Switch state updated:', this.stateManager.getSwitchState());
      
      // Show popup to indicate calculation is happening
      this.showCalculationPopup(data.message);
       console.log('[Caesar] Calculation popup shown');
      
      // The server will handle piece availability naturally - no client-side timeout needed
      // If pieces are available, server will respond with countdown
      // If no pieces are available, server will respond with CaesarNoSwitchAvailable immediately
      
      // Show popup on pre-Caesar state
      // Add movement block to board
      const board = document.querySelector('.cg-board');
      if (board) {
        board.classList.add('caesar-movement-blocked');
        // console.log('[Caesar] Board movement blocked');
      }
      
      // console.log('[Caesar] === PRE-CAESAR STATE PROCESSED ===');
    } catch (e) {
      console.error('[Caesar][Error] handlePreCaesarState failed:', e);
    }
  }

  // Show calculation popup
  private showCalculationPopup(message: string): void {
    try {
      // Create a popup to show that Stockfish calculation is in progress
      const popup = document.createElement('div');
      popup.className = 'caesar-calculation-popup';
      popup.innerHTML = `
        <div class="caesar-calculation-content">
          <div class="caesar-icon">🎯</div>
          <div class="caesar-title">CAESAR MOVE</div>
          <div class="caesar-calculation-message">${message}</div>
          <div class="caesar-spinner"></div>
          <div class="caesar-calculation-subtitle">Please wait...</div>
        </div>
      `;
      document.body.appendChild(popup);
      // Store reference to remove later
      this.calculationPopup = popup;
    } catch (e) {
      console.error('[Caesar][Error] showCalculationPopup failed:', e);
    }
  }

  // Remove calculation popup
  private removeCalculationPopup(): void {
    try {
      if (this.calculationPopup) {
        document.body.removeChild(this.calculationPopup);
        this.calculationPopup = null;
      }
    } catch (e) {
      console.error('[Caesar][Error] removeCalculationPopup failed:', e);
    }
  }

  private handleEventStart(data: any): void {
    try {
      // console.log('[Caesar] Event start:', data);
      this.stateManager.updateSwitchState({
        active: true,
        switchColor: data.color,
        pieceColorBeingSwitched: data.pieceColor
      });
      this.disableMovement();
    } catch (e) {
      console.error('[Caesar][Error] handleEventStart failed:', e);
    }
  }

  private handleEventCountdown(data: any): void {
    try {
      // console.log('[Caesar] Event countdown:', data);
      this.stateManager.updateSwitchState({
        countdown: data.countdown
      });
      this.startCountdown(data.countdown);
    } catch (e) {
      console.error('[Caesar][Error] handleEventCountdown failed:', e);
    }
  }

  // --- COUNTDOWN MANAGEMENT ---
  private startCountdown(duration: number): void {
    try {
      this.stopCountdown();
      this.stateManager.updateSwitchState({ countdown: duration });
      this.ctrl.redraw(); // Ensure UI updates immediately

      if (duration > 0) {
        this.countdownInterval = window.setInterval(() => {
          try {
            const currentCountdown = this.stateManager.getSwitchState().countdown;
            // console.log(`[Caesar] Countdown tick: ${currentCountdown}`);
            if (currentCountdown <= 1) {
              this.stopCountdown();
              this.handleCountdownExpired();
            } else {
              this.stateManager.updateSwitchState({ countdown: currentCountdown - 1 });
              this.ctrl.redraw(); // Force UI update on every tick
            }
          } catch (e) {
            console.error('[Caesar][Error] Countdown tick handler failed:', e);
          }
        }, 1000);
      }
    } catch (e) {
      console.error('[Caesar][Error] startCountdown failed:', e);
    }
  }

  private stopCountdown(): void {
    try {
      if (this.countdownInterval !== undefined) {
        clearInterval(this.countdownInterval);
        this.countdownInterval = undefined;
      }
    } catch (e) {
      console.error('[Caesar][Error] stopCountdown failed:', e);
    }
  }

  private handleCountdownStarted(data: any): void {
    try {
      // console.log('[Caesar] Countdown started:', data);
      // Only start the countdown if not already active or if the value is different
      const currentState = this.stateManager.getSwitchState();
      if (!currentState.active || currentState.countdown !== data.countdown) {
        this.removeCalculationPopup();
        
        // Server naturally responds with countdown when piece is selected
        console.log('[Caesar] Countdown started - calculation completed successfully');
        
        this.stateManager.updateSwitchState({
          active: true,
          countdown: data.countdown,
          highlightedSquares: data.squares || [],
          switchColor: data.color,
          pieceColorBeingSwitched: data.pieceColor
        });
        this.applyHighlights(data.squares || [], data.color);
        this.startCountdown(data.countdown);
        // console.log(`[Caesar] Initial countdown started with ${data.countdown} seconds.`);
      }
      // Remove movement block
      const board = document.querySelector('.cg-board');
      if (board) board.classList.remove('caesar-movement-blocked');
      // Highlight the switching piece
      if (data && data.square) {
        const squareEl = document.querySelector(`[data-key="${data.square}"]`);
        if (squareEl) squareEl.classList.add('caesar-piece-highlight');
        // Remove highlight after countdown or on switch
        setTimeout(() => {
          try {
            if (squareEl) squareEl.classList.remove('caesar-piece-highlight');
          } catch (e) {
            console.error('[Caesar][Error] Removing piece highlight failed:', e);
          }
        }, (data.countdown || 10) * 1000);
      }
    } catch (e) {
      console.error('[Caesar][Error] handleCountdownStarted failed:', e);
    }
  }

  private handlePieceSwitched(data: any): void {
    try {
      this.stopCountdown();
      console.log('[Caesar] Piece switched:', data);
      this.clearSwitchState();
      this.enableMovement();
      this.ctrl.redraw();
      this.playSwitchSound();
    } catch (e) {
      console.error('[Caesar][Error] handlePieceSwitched failed:', e);
    }
  }

  // Public method to handle switch blocked events from websocket
  public handleSwitchBlockedEvent(data: any): void {
    this.handleSwitchBlocked(data);
  }

  private handleSwitchBlocked(data: any): void {
    try {
      console.log('[DEBUG][handleSwitchBlocked] === METHOD CALLED ===');
      console.log('[DEBUG][handleSwitchBlocked] Called with data:', data);
      console.log('[DEBUG][handleSwitchBlocked] Current switch state before processing:', this.stateManager.getSwitchState());
      
      // IMMEDIATE STOP - CRITICAL FIX
      console.log('[DEBUG][handleSwitchBlocked] About to stop countdown...');
      this.stopCountdown();
      console.log('[DEBUG][handleSwitchBlocked] Countdown stopped');
      
      // Clear switch state immediately
      console.log('[DEBUG][handleSwitchBlocked] About to clear switch state...');
      this.clearSwitchState();
      console.log('[DEBUG][handleSwitchBlocked] Switch state cleared, new state:', this.stateManager.getSwitchState());
      
      // Enable movement immediately
      console.log('[DEBUG][handleSwitchBlocked] About to enable movement...');
      this.enableMovement();
      console.log('[DEBUG][handleSwitchBlocked] Movement enabled');
      
      // Update token state from backend arrays
      if (data && Array.isArray(data.whiteTokenClickedOrder) && Array.isArray(data.blackTokenClickedOrder)) {
        console.log('[DEBUG][handleSwitchBlocked] Updating token state from backend...');
        this.stateManager.updateData({
          whiteTokenClickedOrder: data.whiteTokenClickedOrder,
          blackTokenClickedOrder: data.blackTokenClickedOrder
        });
        console.log('[DEBUG][handleSwitchBlocked] Token state updated from backend');
      } else {
        console.log('[DEBUG][handleSwitchBlocked] No token clicked order data in event:', data);
      }
      
      // Animate the used token (fade effect)
      if (data && typeof data.color === 'string' && typeof data.index === 'number') {
        console.log('[DEBUG][handleSwitchBlocked] Animating token use...');
        this.animateTokenUse(data.color, data.index);
        console.log(`[DEBUG][handleSwitchBlocked] Animated token use: color=${data.color}, index=${data.index}`);
      } else {
        console.log('[DEBUG][handleSwitchBlocked] No color/index data for token animation:', data);
      }
      
      // FORCE IMMEDIATE UI UPDATE
      console.log('[DEBUG][handleSwitchBlocked] About to redraw UI...');
      this.ctrl.redraw();
      console.log('[DEBUG][handleSwitchBlocked] UI redrawn');
      
      // Play block sound
      console.log('[DEBUG][handleSwitchBlocked] Playing block sound...');
      this.playBlockSound();
      console.log('[DEBUG][handleSwitchBlocked] Block sound played');
      
      // Additional cleanup to ensure everything is reset
      console.log('[DEBUG][handleSwitchBlocked] Additional cleanup...');
      this.removeCalculationPopup();
      this.clearHighlights();
      
      console.log('[DEBUG][handleSwitchBlocked] === TOKEN USAGE COMPLETED SUCCESSFULLY ===');
    } catch (e) {
      console.error('[Caesar][Error] handleSwitchBlocked failed:', e);
      
      // Fallback cleanup in case of error
      try {
        console.log('[DEBUG][handleSwitchBlocked] Fallback cleanup...');
        this.stopCountdown();
        this.clearSwitchState();
        this.enableMovement();
        this.ctrl.redraw();
        console.log('[Caesar] Fallback cleanup completed after error');
      } catch (fallbackError) {
        console.error('[Caesar][Error] Fallback cleanup failed:', fallbackError);
      }
    }
  }

  private handleTokensUpdate(data: any): void {
    try {
      console.log('[Caesarv] === HANDLING caesarTokens UPDATE ===');
      console.log('[Caesarv] Token update data:', JSON.stringify(data, null, 2));
      
      // Update token state from backend
      if (data && typeof data.whiteTokens === 'number' && typeof data.blackTokens === 'number') {
        
        console.log('[Caesarv] Updating token state from backend...');
        
        // Get current token counts before update
        const currentWhiteTokens = this.stateManager.getTokenCount('white');
        const currentBlackTokens = this.stateManager.getTokenCount('black');
        
        console.log('[Caesarv] Current token counts:', { currentWhiteTokens, currentBlackTokens });
        console.log('[Caesarv] New token counts:', { white: data.whiteTokens, black: data.blackTokens });
        
        // Prepare update data
        const updateData: any = {
          whiteTokens: data.whiteTokens,
          blackTokens: data.blackTokens,
        };
        
        // Include click orders if available
        if (Array.isArray(data.whiteTokenClickedOrder)) {
          updateData.whiteTokenClickedOrder = data.whiteTokenClickedOrder;
          console.log('[Caesarv] Including white token click orders:', data.whiteTokenClickedOrder);
        } else {
          console.log('[Caesarv] No white token click orders in data, will infer from counts');
        }
        
        if (Array.isArray(data.blackTokenClickedOrder)) {
          updateData.blackTokenClickedOrder = data.blackTokenClickedOrder;
          console.log('[Caesarv] Including black token click orders:', data.blackTokenClickedOrder);
        } else {
          console.log('[Caesarv] No black token click orders in data, will infer from counts');
        }
        
        this.stateManager.updateData(updateData);
        
        // CRITICAL FIX: Apply visual feedback based on click order arrays
        if (Array.isArray(data.whiteTokenClickedOrder)) {
          data.whiteTokenClickedOrder.forEach((clickOrder: number, index: number) => {
            if (clickOrder > 0) {
              console.log(`[Caesarv] Applying fade to white token ${index} (clickOrder: ${clickOrder})`);
              this.applyTokenVisualFeedback('white', index);
            }
          });
        }
        
        if (Array.isArray(data.blackTokenClickedOrder)) {
          data.blackTokenClickedOrder.forEach((clickOrder: number, index: number) => {
            if (clickOrder > 0) {
              console.log(`[Caesarv] Applying fade to black token ${index} (clickOrder: ${clickOrder})`);
              this.applyTokenVisualFeedback('black', index);
            }
          });
        }
        
        // CRITICAL FIX: Force UI update to ensure visual changes are applied
        setTimeout(() => {
          this.forceTokenUIUpdate();
        }, 100); // Small delay to ensure DOM is ready
        
        console.log('[Caesarv] Token state updated, triggering redraw...');
        this.ctrl.redraw();
      } else {
        console.warn('[Caesarv] Invalid token update data - missing token counts:', data);
      }
    } catch (e) {
      console.error('[Caesar][Error] handleTokensUpdate failed:', e);
    }
  }

  // Apply visual feedback to a specific token
  private applyTokenVisualFeedback(color: Color, index: number): void {
    try {
      console.log(`[Caesarv] Applying visual feedback to ${color} token ${index}...`);
      
      // Find the token element in the DOM
      const tokenList = document.querySelector(`.token-list.${color}-tokens`);
      if (!tokenList) {
        console.warn(`[Caesarv] Token list not found for color: ${color}`);
        return;
      }
      
      const tokenContainers = tokenList.querySelectorAll('.token-container');
      const tokenContainer = tokenContainers[index];
      if (!tokenContainer) {
        console.warn(`[Caesarv] Token container not found for ${color} token ${index}`);
        return;
      }
      
      const tokenElement = tokenContainer.querySelector('.token') as HTMLElement;
      if (!tokenElement) {
        console.warn(`[Caesarv] Token element not found for ${color} token ${index}`);
        return;
      }
      
      console.log(`[Caesarv] Found token element for ${color} token ${index}, applying visual feedback...`);
      
      // Apply visual feedback
      tokenElement.style.opacity = '0.6';
      tokenElement.style.pointerEvents = 'none';
      tokenElement.classList.add('token-clicked', 'token-used-animate');
      tokenElement.style.background = 'linear-gradient(135deg, #666, #555)';
      tokenElement.style.borderColor = '#666';
      tokenElement.style.color = '#ccc';
      
      // Remove animation after 500ms but keep the faded state
      setTimeout(() => {
        try {
          tokenElement.classList.remove('token-used-animate');
          // Keep the faded state for used tokens
          tokenElement.style.opacity = '0.6';
          console.log(`[Caesarv] Animation removed for ${color} token ${index}`);
        } catch (e) {
          console.error('[Caesar][Error] Removing token animation failed:', e);
        }
      }, 500);
      
      console.log(`[Caesarv] Applied visual feedback to ${color} token ${index}`);
    } catch (e) {
      console.error('[Caesar][Error] applyTokenVisualFeedback failed:', e);
    }
  }

  private handleCountdownExpired(): void {
    try {
      // console.log('[Caesar] Countdown expired');
      this.clearSwitchState();
      this.enableMovement();
      this.ctrl.redraw();
    } catch (e) {
      console.error('[Caesar][Error] handleCountdownExpired failed:', e);
    }
  }

  // Movement control
  private disableMovement(): void {
    try {
      if (!this.chessground) {
        console.warn('[Caesar] Cannot disable movement - chessground not initialized');
        return;
      }
      
      const movementState = this.stateManager.getMovementState();
      if (!movementState.locked) {
        this.stateManager.updateMovementState({
          originalMovableState: {
            color: this.chessground.state.movable.color,
            dests: this.chessground.state.movable.dests
          },
          locked: true
        });
        
        this.chessground.set({
          movable: {
            color: undefined,
            dests: new Map(),
            free: false
          }
        });
      }
    } catch (e) {
      console.error('[Caesar][Error] disableMovement failed:', e);
    }
  }

  private enableMovement(): void {
    try {
      if (!this.chessground) {
        console.warn('[Caesar] Cannot enable movement - chessground not initialized');
        return;
      }
      
      const movementState = this.stateManager.getMovementState();
      if (movementState.locked && movementState.originalMovableState) {
        // Temporarily disable movement protection
        this.movementProtectionEnabled = false;
        
        // Restore movement
        this.chessground.set({
          movable: movementState.originalMovableState
        });
        
        // Re-enable movement protection
        this.movementProtectionEnabled = true;
        
        // Reset movement state
        this.stateManager.resetMovementState();
        
        // console.log('[Caesar] Movement successfully restored');
      }
    } catch (e) {
      console.error('[Caesar][Error] enableMovement failed:', e);
    }
  }

  // Highlighting
  private applyHighlights(squares: Key[], color: Color): void {
    try {
      this.uiRenderer.applyHighlights(squares, color);
    } catch (e) {
      console.error('[Caesar][Error] applyHighlights failed:', e);
    }
  }

  private clearHighlights(): void {
    try {
      this.uiRenderer.clearHighlights();
    } catch (e) {
      console.error('[Caesar][Error] clearHighlights failed:', e);
    }
  }

  // State management
  private clearSwitchState(): void {
    try {
      this.stateManager.clearSwitchState();
      this.clearHighlights();
      this.stopCountdown();
      this.removeCalculationPopup();
    } catch (e) {
      console.error('[Caesar][Error] clearSwitchState failed:', e);
    }
  }

  // Public API
  useToken(color: Color, index?: number): void {
    try {
      if (this.stateManager.getTokenCount(color) > 0) {
        // Use provided index or default to 0 if not specified
        const tokenIndex = index ?? 0;
        this.webSocketHandler.sendTokenUsage(color, tokenIndex);
      }
    } catch (e) {
      console.error('[Caesar][Error] useToken failed:', e);
    }
  }

  async initiateSwitch(color: Color): Promise<void> {
    try {
      const data = this.stateManager.getData();
      if (data.mode === 'playerInitiated' && !data.playerInitiatedUsed.includes(color)) {
        // Send switch request to backend
        this.webSocketHandler.sendInitiateSwitch(color);
      }
    } catch (e) {
      console.error('[Caesar][Error] initiateSwitch failed:', e);
    }
  }

  canUseToken(color: Color): boolean {
    try {
      return this.stateManager.getTokenCount(color) > 0;
    } catch (e) {
      console.error('[Caesar][Error] canUseToken failed:', e);
      return false;
    }
  }

  canInitiateSwitch(color: Color): boolean {
    try {
      const data = this.stateManager.getData();
      return data.mode === 'playerInitiated' && 
             !data.playerInitiatedUsed.includes(color);
    } catch (e) {
      console.error('[Caesar][Error] canInitiateSwitch failed:', e);
      return false;
    }
  }

  isCountdownActive(): boolean {
    try {
      return this.stateManager.getSwitchState().active;
    } catch (e) {
      console.error('[Caesar][Error] isCountdownActive failed:', e);
      return false;
    }
  }

  // Rendering
  render(): VNode {
    try {
      return this.uiRenderer.render();
    } catch (e) {
      console.error('[Caesar][Error] render failed:', e);
      return h('div.caesar-plugin.error', 'Error rendering Caesar plugin');
    }
  }

  // Cleanup
  destroy(): void {
    try {
      this.stopCountdown();
      this.clearHighlights();
      this.enableMovement();
      this.ctrl.redraw();
      this.removeCalculationPopup();
    } catch (e) {
      console.error('[Caesar][Error] destroy failed:', e);
    }
  }

  // Sound effects
  private playSwitchSound(): void {
    try {
      // Play switch sound effect
      console.log('[Caesar] Playing switch sound');
    } catch (e) {
      console.error('[Caesar][Error] playSwitchSound failed:', e);
    }
  }

  private playBlockSound(): void {
    try {
      // Play block sound effect
      console.log('[Caesar] Playing block sound');
    } catch (e) {
      console.error('[Caesar][Error] playBlockSound failed:', e);
    }
  }

  // Reconnection handling
  onReconnection(): void {
    try {
      // console.log('[Caesar] Reconnection - syncing state');
      this.webSocketHandler.sendTimerSync();
    } catch (e) {
      console.error('[Caesar][Error] onReconnection failed:', e);
    }
  }

  public handleNoSwitchAvailable(data: any): void {
    try {
      console.log('[Caesar] === NO SWITCH AVAILABLE - CLEANING UP STATE ===');
      console.log('[Caesar] Received data:', data);
      
      // Stop any active countdown
      this.stopCountdown();
      console.log('[Caesar] Countdown stopped');
      
      // Remove calculation popup if present
      if (this.calculationPopup) {
        this.removeCalculationPopup();
        console.log('[Caesar] Calculation popup removed');
      } else {
        console.log('[Caesar] No calculation popup to remove');
      }
      
      // Clear all Caesar state completely
      this.stateManager.clearSwitchState();
      console.log('[Caesar] Switch state cleared');
      
      // Clear any highlights
      this.clearHighlights();
      console.log('[Caesar] Highlights cleared');
      
      // Ensure movement is enabled
      this.enableMovement();
      console.log('[Caesar] Movement enabled');
      
             // Reset ground configuration to normal state 
       // Let the controller handle ground configuration reset via redraw
       console.log('[Caesar] Ground configuration will be reset via redraw');
      
      // Trigger redraw to update UI
      this.ctrl.redraw();
      console.log('[Caesar] UI redraw triggered');
      
      // Show message to user
      const message = data.message || 'No switch available this time, game will continue';
      site.announce({ msg: message });
      console.log('[Caesar] Message announced:', message);
      
      console.log('[Caesar] === STATE CLEANUP COMPLETE - GAME CONTINUES NORMALLY ===');
    } catch (e) {
      console.error('[Caesar][Error] handleNoSwitchAvailable failed:', e);
      
      // Fallback cleanup in case of error
      try {
        this.stateManager.clearSwitchState();
        this.enableMovement();
        this.ctrl.redraw();
        console.log('[Caesar] Fallback cleanup completed');
      } catch (fallbackError) {
        console.error('[Caesar][Error] Fallback cleanup failed:', fallbackError);
      }
    }
  }

  // Animate token usage (pop effect)
  private animateTokenUse(color: Color, index: number): void {
    try {
      // Find the token button in the DOM
      const tokenList = document.querySelector(`.token-list.${color}-tokens`);
      if (!tokenList) return;
      const tokenContainers = tokenList.querySelectorAll('.token-container');
      const tokenContainer = tokenContainers[index];
      if (!tokenContainer) return;
      const tokenButton = tokenContainer.querySelector('.token');
      if (!tokenButton) return;
      tokenButton.classList.add('token-used-animate');
      setTimeout(() => {
        try {
          tokenButton.classList.remove('token-used-animate');
        } catch (e) {
          console.error('[Caesar][Error] Removing token animation failed:', e);
        }
      }, 500);
    } catch (e) {
      console.error('[Caesar][Error] animateTokenUse failed:', e);
    }
  }

  // CRITICAL FIX: Force UI update to ensure visual changes are applied
  private forceTokenUIUpdate(): void {
    try {
      console.log('[Caesarv] Forcing token UI update...');
      
      const data = this.stateManager.getData();
      
      // Apply visual feedback based on click order arrays
      data.whiteTokenClickedOrder.forEach((clickOrder: number, index: number) => {
        if (clickOrder > 0) {
          // This token was used - apply fade effect
          this.applyTokenVisualFeedback('white', index);
        }
      });
      
      data.blackTokenClickedOrder.forEach((clickOrder: number, index: number) => {
        if (clickOrder > 0) {
          // This token was used - apply fade effect
          this.applyTokenVisualFeedback('black', index);
        }
      });
      
      console.log('[Caesarv] Token UI update completed');
    } catch (e) {
      console.error('[Caesarv][Error] forceTokenUIUpdate failed:', e);
    }
  }
} 