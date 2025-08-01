import { Color } from 'chessground/types';
import { CaesarData, SwitchState, MovementState, CaesarToken } from './types';

export class CaesarStateManager {
  private data: CaesarData;
  private switchState: SwitchState;
  private movementState: MovementState;
  private tokens: Map<Color, CaesarToken[]>;
  private processedEvents: Set<string> = new Set();
  private lastEventTime: number = 0;
  private readonly EVENT_DEBOUNCE_TIME = 2000;

  constructor(initialData: CaesarData) {
    try {
    this.data = initialData;
    this.switchState = {
      active: false,
      countdown: 0,
      switchColor: null,
      pieceColorBeingSwitched: null,
      highlightedSquares: [],
      selectedSquare: null
    };
    this.movementState = {
      originalMovableState: null,
      locked: false
    };
    this.tokens = this.initializeTokens();
    } catch (e) {
      console.error('[Caesar][Error] CaesarStateManager constructor failed:', e);
    }
  }

  private initializeTokens(): Map<Color, CaesarToken[]> {
    try {
    const tokens = new Map<Color, CaesarToken[]>();
    
    // Initialize white tokens
    const whiteTokens = Array(3).fill(null).map((_, i) => ({
      color: 'white' as Color,
      index: i,
      used: (this.data.whiteTokenClickedOrder[i] || 0) > 0,
      clickOrder: this.data.whiteTokenClickedOrder[i] || 0
    }));
    tokens.set('white', whiteTokens);
    
    // Initialize black tokens
    const blackTokens = Array(3).fill(null).map((_, i) => ({
      color: 'black' as Color,
      index: i,
      used: (this.data.blackTokenClickedOrder[i] || 0) > 0,
      clickOrder: this.data.blackTokenClickedOrder[i] || 0
    }));
    tokens.set('black', blackTokens);
    
    console.log('[Caesar] Initialized tokens:', {
      white: whiteTokens.map(t => ({ used: t.used, clickOrder: t.clickOrder })),
      black: blackTokens.map(t => ({ used: t.used, clickOrder: t.clickOrder }))
    });

    return tokens;
    } catch (e) {
      console.error('[Caesar][Error] initializeTokens failed:', e);
      return new Map();
    }
  }

  // Data getters
  getData(): CaesarData {
    try {
    return { ...this.data };
    } catch (e) {
      console.error('[Caesar][Error] getData failed:', e);
      return this.data;
    }
  }

  getSwitchState(): SwitchState {
    try {
    return { ...this.switchState };
    } catch (e) {
      console.error('[Caesar][Error] getSwitchState failed:', e);
      return this.switchState;
    }
  }

  getMovementState(): MovementState {
    try {
    return { ...this.movementState };
    } catch (e) {
      console.error('[Caesar][Error] getMovementState failed:', e);
      return this.movementState;
    }
  }

  getTokens(color: Color): CaesarToken[] {
    try {
    return this.tokens.get(color)?.map(t => ({ ...t })) || [];
    } catch (e) {
      console.error('[Caesar][Error] getTokens failed:', e);
      return [];
    }
  }

  getTokenCount(color: Color): number {
    try {
    return this.tokens.get(color)?.filter(t => !t.used).length || 0;
    } catch (e) {
      console.error('[Caesar][Error] getTokenCount failed:', e);
      return 0;
    }
  }

  // State updates
  updateData(newData: Partial<CaesarData>): void {
    try {
    this.data = { ...this.data, ...newData };
    } catch (e) {
      console.error('[Caesar][Error] updateData failed:', e);
    }
  }

  updateSwitchState(updates: Partial<SwitchState>): void {
    try {
    this.switchState = { ...this.switchState, ...updates };
    } catch (e) {
      console.error('[Caesar][Error] updateSwitchState failed:', e);
    }
  }

  updateMovementState(updates: Partial<MovementState>): void {
    try {
    this.movementState = { ...this.movementState, ...updates };
    } catch (e) {
      console.error('[Caesar][Error] updateMovementState failed:', e);
    }
  }

  // Token management
  // useToken should only be called in response to backend events, not from UI click handlers
  useToken(color: Color, index: number): boolean {
    try {
    const colorTokens = this.tokens.get(color);
    if (!colorTokens || index >= colorTokens.length) return false;
    
    const token = colorTokens[index];
    if (token.used) return false;
    
    token.used = true;
    token.clickOrder = this.data.tokenClickOrder + 1;
    this.data.tokenClickOrder++;
    
    // Update data arrays
    if (color === 'white') {
      this.data.whiteTokenClickedOrder[index] = token.clickOrder;
      this.data.whiteTokens--;
    } else {
      this.data.blackTokenClickedOrder[index] = token.clickOrder;
      this.data.blackTokens--;
    }
    
    return true;
    } catch (e) {
      console.error('[Caesar][Error] useToken failed:', e);
      return false;
    }
  }

  canUseToken(color: Color, index: number): boolean {
    try {
    const colorTokens = this.tokens.get(color);
    if (!colorTokens || index >= colorTokens.length) return false;
    
    const token = colorTokens[index];
    return !token.used && this.getTokenCount(color) > 0;
    } catch (e) {
      console.error('[Caesar][Error] canUseToken failed:', e);
      return false;
    }
  }

  // Event deduplication
  isEventProcessed(eventId: string): boolean {
    try {
    return this.processedEvents.has(eventId);
    } catch (e) {
      console.error('[Caesar][Error] isEventProcessed failed:', e);
      return false;
    }
  }

  markEventProcessed(eventId: string): void {
    try {
    this.processedEvents.add(eventId);
    this.lastEventTime = Date.now();
    } catch (e) {
      console.error('[Caesar][Error] markEventProcessed failed:', e);
    }
  }

  shouldDebounceEvent(): boolean {
    try {
      // CRITICAL FIX: Don't debounce token events to ensure they always get through
      const now = Date.now();
      const timeSinceLastEvent = now - this.lastEventTime;
      
      // Only debounce if it's been less than the debounce time
      const shouldDebounce = timeSinceLastEvent < this.EVENT_DEBOUNCE_TIME;
      
      // Update last event time
      this.lastEventTime = now;
      
      return shouldDebounce;
    } catch (e) {
      console.error('[Caesar][Error] shouldDebounceEvent failed:', e);
      return false;
    }
  }

  isCountdownActive(): boolean {
    return !!this.switchState.active && this.switchState.countdown > 0;
  }

  // Cleanup - removed duplicate clearSwitchState method

  resetMovementState(): void {
    try {
    this.movementState = {
      originalMovableState: null,
      locked: false
    };
    } catch (e) {
      console.error('[Caesar][Error] resetMovementState failed:', e);
    }
  }

  // State validation and synchronization
  validateState(backendData: any): boolean {
    try {
      // Validate token counts match backend
      const backendWhiteTokens = backendData.whiteTokens || 0;
      const backendBlackTokens = backendData.blackTokens || 0;
      const frontendWhiteTokens = this.getTokenCount('white');
      const frontendBlackTokens = this.getTokenCount('black');
      
      console.log('[Caesarv] State validation check:', {
        backend: { white: backendWhiteTokens, black: backendBlackTokens },
        frontend: { white: frontendWhiteTokens, black: frontendBlackTokens }
      });
      
      const tokenCountsMatch = 
        backendWhiteTokens === frontendWhiteTokens && 
        backendBlackTokens === frontendBlackTokens;
      
      if (!tokenCountsMatch) {
        console.warn('[Caesarv] Token count mismatch detected:', {
          backend: { white: backendWhiteTokens, black: backendBlackTokens },
          frontend: { white: frontendWhiteTokens, black: frontendBlackTokens }
        });
        return false;
      }
      
      // Validate switch state consistency
      const hasBackendPendingSwitch = !!backendData.pendingSwitch;
      const hasFrontendActiveSwitch = this.switchState.active;
      
      if (hasBackendPendingSwitch !== hasFrontendActiveSwitch) {
        console.warn('[Caesarv] Switch state mismatch detected:', {
          backend: { hasPendingSwitch: hasBackendPendingSwitch },
          frontend: { hasActiveSwitch: hasFrontendActiveSwitch }
        });
        return false;
      }
      
      // CRITICAL FIX: Validate token click orders
      if (backendData.whiteTokenClickedOrder && backendData.blackTokenClickedOrder) {
        const backendWhiteOrder = backendData.whiteTokenClickedOrder;
        const backendBlackOrder = backendData.blackTokenClickedOrder;
        const frontendWhiteOrder = this.data.whiteTokenClickedOrder;
        const frontendBlackOrder = this.data.blackTokenClickedOrder;
        
        const whiteOrderMatch = JSON.stringify(backendWhiteOrder) === JSON.stringify(frontendWhiteOrder);
        const blackOrderMatch = JSON.stringify(backendBlackOrder) === JSON.stringify(frontendBlackOrder);
        
        if (!whiteOrderMatch || !blackOrderMatch) {
          console.warn('[Caesarv] Token click order mismatch detected:', {
            backend: { white: backendWhiteOrder, black: backendBlackOrder },
            frontend: { white: frontendWhiteOrder, black: frontendBlackOrder }
          });
          return false;
        }
      }
      
      return true;
    } catch (e) {
      console.error('[Caesarv][Error] validateState failed:', e);
      return false;
    }
  }
  
  // Synchronize state with backend data
  synchronizeWithBackend(backendData: any): void {
    try {
      console.log('[Caesarv] Synchronizing state with backend data:', backendData);
      
      // CRITICAL FIX: Handle backend showing 0 tokens
      if (backendData.whiteTokens === 0 && backendData.blackTokens === 0) {
        console.log('[Caesarv] Backend shows 0 tokens - resetting to initial state');
        this.updateData({
          whiteTokens: 3,
          blackTokens: 3,
          whiteTokenClickedOrder: [0, 0, 0],
          blackTokenClickedOrder: [0, 0, 0]
        });
        this.updateInternalTokenState();
        return;
      }
      
      // Update token counts from backend
      if (backendData.whiteTokens !== undefined && backendData.blackTokens !== undefined) {
        this.updateTokenCountsFromBackend(backendData.whiteTokens, backendData.blackTokens);
      }
      
      // CRITICAL FIX: Update switch state from backend
      if (backendData.pendingSwitch !== undefined) {
        this.updateSwitchStateFromBackend(backendData.pendingSwitch);
      } else {
        // CRITICAL FIX: If backend has no pending switch, clear frontend switch state
        console.log('[Caesarv] Backend has no pending switch - clearing frontend switch state');
        this.clearSwitchState();
      }
      
      // Update token click orders from backend
      if (backendData.whiteTokenClickedOrder && backendData.blackTokenClickedOrder && 
          Array.isArray(backendData.whiteTokenClickedOrder) && Array.isArray(backendData.blackTokenClickedOrder) &&
          backendData.whiteTokenClickedOrder.length > 0 && backendData.blackTokenClickedOrder.length > 0) {
        this.updateTokenClickOrdersFromBackend(
          backendData.whiteTokenClickedOrder,
          backendData.blackTokenClickedOrder
        );
      }
      
      console.log('[Caesarv] State synchronization completed');
    } catch (e) {
      console.error('[Caesarv][Error] synchronizeWithBackend failed:', e);
    }
  }
  
  // Update token counts from backend data
  updateTokenCountsFromBackend(whiteTokens: number, blackTokens: number): void {
    try {
      console.log('[Caesar] Updating token counts from backend:', { whiteTokens, blackTokens });
      
      // Update the data with new token counts
      this.updateData({
        whiteTokens: whiteTokens,
        blackTokens: blackTokens
      });
      
      // Update the used status based on the difference
      const currentWhiteTokens = this.getTokenCount('white');
      const currentBlackTokens = this.getTokenCount('black');
      
      console.log('[Caesar] Current token counts:', { currentWhiteTokens, currentBlackTokens });
      
      // If tokens decreased, mark the appropriate tokens as used
      if (whiteTokens < currentWhiteTokens) {
        const usedIndex = this.data.whiteTokenClickedOrder.findIndex(order => order === 0);
        if (usedIndex !== -1) {
          this.data.whiteTokenClickedOrder[usedIndex] = Date.now();
          console.log('[Caesar] Marked white token', usedIndex, 'as used');
        }
      }
      
      if (blackTokens < currentBlackTokens) {
        const usedIndex = this.data.blackTokenClickedOrder.findIndex(order => order === 0);
        if (usedIndex !== -1) {
          this.data.blackTokenClickedOrder[usedIndex] = Date.now();
          console.log('[Caesar] Marked black token', usedIndex, 'as used');
        }
      }
      
      // CRITICAL FIX: Update the internal token state
      this.updateInternalTokenState();
      
      console.log('[Caesar] Token counts updated successfully');
    } catch (e) {
      console.error('[Caesar][Error] updateTokenCountsFromBackend failed:', e);
    }
  }

  // CRITICAL FIX: Update internal token state based on click orders
  private updateInternalTokenState(): void {
    try {
      // Update white tokens
      const whiteTokens = this.tokens.get('white') || [];
      whiteTokens.forEach((token, index) => {
        const clickOrder = this.data.whiteTokenClickedOrder[index] || 0;
        token.used = clickOrder > 0;
        token.clickOrder = clickOrder;
      });
      
      // Update black tokens
      const blackTokens = this.tokens.get('black') || [];
      blackTokens.forEach((token, index) => {
        const clickOrder = this.data.blackTokenClickedOrder[index] || 0;
        token.used = clickOrder > 0;
        token.clickOrder = clickOrder;
      });
      
      console.log('[Caesar] Internal token state updated');
    } catch (e) {
      console.error('[Caesar][Error] updateInternalTokenState failed:', e);
    }
  }
  
  // Update switch state from backend data
  private updateSwitchStateFromBackend(pendingSwitch: any): void {
    try {
      if (pendingSwitch) {
        // Backend has a pending switch, activate frontend state
        this.switchState = {
          active: true,
          countdown: 10, // Default countdown
          switchColor: pendingSwitch.color || null,
          pieceColorBeingSwitched: pendingSwitch.color || null,
          highlightedSquares: pendingSwitch.square ? [pendingSwitch.square] : [],
          selectedSquare: pendingSwitch.square || null
        };
      } else {
        // No pending switch, clear frontend state
        this.clearSwitchState();
      }
      
      console.log('[Caesar] Switch state updated from backend:', { pendingSwitch });
    } catch (e) {
      console.error('[Caesar][Error] updateSwitchStateFromBackend failed:', e);
    }
  }
  
  // Update token click orders from backend data
  private updateTokenClickOrdersFromBackend(
    whiteTokenClickedOrder: number[], 
    blackTokenClickedOrder: number[]
  ): void {
    try {
      this.data.whiteTokenClickedOrder = [...whiteTokenClickedOrder];
      this.data.blackTokenClickedOrder = [...blackTokenClickedOrder];
      
      // Update token click orders in token objects
      const whiteTokenList = this.tokens.get('white') || [];
      const blackTokenList = this.tokens.get('black') || [];
      
      for (let i = 0; i < 3; i++) {
        if (i < whiteTokenList.length) {
          whiteTokenList[i].clickOrder = whiteTokenClickedOrder[i] || 0;
        }
        if (i < blackTokenList.length) {
          blackTokenList[i].clickOrder = blackTokenClickedOrder[i] || 0;
        }
      }
      
      console.log('[Caesar] Token click orders updated from backend');
    } catch (e) {
      console.error('[Caesar][Error] updateTokenClickOrdersFromBackend failed:', e);
    }
  }

  // CRITICAL FIX: Clear switch state
  clearSwitchState(): void {
    try {
      console.log('[Caesarv] Clearing switch state');
      this.switchState = {
        active: false,
        countdown: 0,
        switchColor: null,
        pieceColorBeingSwitched: null,
        highlightedSquares: [],
        selectedSquare: null
      };
      console.log('[Caesarv] Switch state cleared');
    } catch (e) {
      console.error('[Caesarv][Error] clearSwitchState failed:', e);
    }
  }
} 