import { Color } from 'chessground/types';
import { CaesarEvent } from './types';
import { CaesarStateManager } from './state';
import RoundController from '../../ctrl';

export interface WebSocketHandler {
  send: (type: string, data: any) => void;
}

export class CaesarWebSocketHandler {
  private send: WebSocketHandler['send'];
  private stateManager: CaesarStateManager;
  private gameId: string;
  private ctrl: RoundController;

  constructor(send: WebSocketHandler['send'], stateManager: CaesarStateManager, gameId: string, ctrl: RoundController) {
    try {
      this.send = send;
      this.stateManager = stateManager;
      this.gameId = gameId;
      this.ctrl = ctrl;
    } catch (e) {
      console.error('[Caesar][Error] CaesarWebSocketHandler constructor failed:', e);
    }
  }

  // Send messages to backend
  sendTokenUsage(color: Color, index: number): void {
    try {
      const colorStr = color === 'white' ? 'w' : color === 'black' ? 'b' : color;
      if (!this.send) {
        console.error('[Caesar] WebSocket send function is not defined!');
        return;
      }
      
      // Get data from ctrl.data like the old code does
      const playerColor = this.ctrl.data.player?.color;
      const gameState = this.ctrl.data.game;
      const caesarState = (this.ctrl.data.game as any).caesarData || this.ctrl.data.caesarData;
      const isPlayer = this.ctrl.data.player && !this.ctrl.data.player.spectator;
      const playerColorStr = playerColor === 'white' ? 'w' : playerColor === 'black' ? 'b' : playerColor;
      const isCorrectColor = colorStr === playerColorStr;
      
      console.log('[Caesar][DEBUG] Attempting to send caesarToken:', {
        gameId: this.gameId,
        color: colorStr,
        index,
        playerColor,
        playerColorStr,
        isPlayer,
        isCorrectColor,
        caesarState,
        gameState
      });
      
      // Only send if user is a player and color matches
      if (!isPlayer || !playerColor) {
        console.warn('[Caesar][DEBUG] Not sending caesarToken: user is not a player or playerColor is undefined');
        console.log('[Caesar][DEBUG] ctrl.data:', this.ctrl.data);
        return;
      }
      if (!isCorrectColor) {
        console.warn('[Caesar][DEBUG] Not sending caesarToken: color does not match player');
        return;
      }
      
      // TODO: Add more state checks if needed (e.g., only during countdown)
      console.log('[Caesar] About to send caesarToken', { gameId: this.gameId, color: colorStr, index });
      this.send('do', { t: 'caesarToken', d: { gameId: this.gameId, color: colorStr, index } });
      // this.send({ t: 'caesarToken', d: { gameId: this.gameId, color: colorStr } });
    } catch (error) {
      console.error('[Caesar] Error sending token usage:', error);
    }
  }

  sendInitiateSwitch(color: Color): void {
    try {
      // console.log('[Caesar] Sending initiate switch for', color);
      this.send('caesarInitiateSwitch', { color });
    } catch (error) {
      console.error('[Caesar] Error sending initiate switch:', error);
    }
  }

  sendTimerSync(): void {
    try {
      // console.log('[Caesar] Sending timer sync');
      this.send('caesarTimerSync', {});
    } catch (error) {
      console.error('[Caesar] Error sending timer sync:', error);
    }
  }

  // Handle incoming messages
  handleMessage(data: any): CaesarEvent | null {
    try {
    console.log('[Caesarv] === WEBSOCKET handleMessage CALLED ===');
    console.log('[Caesarv] Raw data:', JSON.stringify(data, null, 2));
    
    if (!data || typeof data !== 'object') {
      console.warn('[Caesarv] Invalid data object');
      return null;
    }

    const eventType = data.t;
    const eventData = data.d;
    
    console.log('[Caesarv] Extracted eventType:', eventType);
    console.log('[Caesarv] Extracted eventData:', JSON.stringify(eventData, null, 2));

    if (!eventType || !eventData) {
      console.warn('[Caesarv] Missing eventType or eventData:', { eventType, eventData });
      return null;
    }

    // CRITICAL FIX: Less aggressive deduplication for token updates
    const eventId = `${eventType}_${JSON.stringify(eventData)}`;
    console.log('[Caesarv] Generated eventId:', eventId);
    
    // Allow token updates to pass through even if similar
    if (eventType === 'caesarTokens') {
      console.log('[Caesarv] Token update - allowing through for state sync');
      // Don't check for duplicates for token updates
    } else if (this.stateManager.isEventProcessed(eventId)) {
      console.warn('[Caesarv] Ignoring duplicate event:', eventType, eventId);
      return null;
    }

    // CRITICAL FIX: Don't debounce token events
    if (eventType === 'caesarTokens') {
      console.log('[Caesarv] Token event - skipping debounce check');
    } else if (this.stateManager.shouldDebounceEvent()) {
      console.warn('[Caesarv] Debouncing event:', eventType);
      return null;
    }

    console.log('[Caesarv] Marking event as processed:', eventId);
    this.stateManager.markEventProcessed(eventId);

    // CRITICAL FIX: Validate event data structure
    const validatedEventData = this.validateEventData(eventType, eventData);
    if (!validatedEventData) {
      console.warn('[Caesarv] Invalid event data structure for:', eventType);
      return null;
    }

    const event = {
      type: eventType as CaesarEvent['type'],
      data: validatedEventData
    };
    
    console.log('[Caesarv] Returning event:', JSON.stringify(event, null, 2));
    return event;
    } catch (e) {
      console.error('[Caesar][Error] handleMessage failed:', e);
      return null;
    }
  }

  // CRITICAL FIX: Validate event data structure
  private validateEventData(eventType: string, eventData: any): any {
    try {
      switch (eventType) {
        case 'caesarCountdownStarted':
          return eventData && typeof eventData.countdown === 'number' ? eventData : null;
        case 'caesarSwitchBlocked':
          return eventData && typeof eventData.color === 'string' && typeof eventData.index === 'number' ? eventData : null;
        case 'caesarTokens':
          return eventData && typeof eventData.whiteTokens === 'number' && typeof eventData.blackTokens === 'number' ? eventData : null;
        case 'caesarPieceSwitched':
          return eventData && eventData.square ? eventData : null;
        case 'preCaesarState':
          return eventData && eventData.message ? eventData : null;
        case 'caesarNoSwitchAvailable':
          return eventData ? eventData : null;
        default:
          return eventData; // Allow unknown event types
      }
    } catch (e) {
      console.error('[Caesar][Error] validateEventData failed:', e);
      return null;
    }
  }

  // Process specific event types
  processEvent(event: CaesarEvent): void {
    try {
      switch (event.type) {
      case 'caesar_event_start':
        this.handleEventStart(event.data);
        break;
      case 'caesar_event_countdown':
        this.handleEventCountdown(event.data);
        break;
      case 'caesarPieceSwitched':
        this.handlePieceSwitched(event.data);
        break;
      case 'caesarSwitchBlocked':
        // Forward to plugin instead of handling locally
        this.ctrl.caesarPlugin?.handleSwitchBlockedEvent(event.data);
        break;
      case 'caesarTokens':
        this.handleTokensUpdate(event.data);
        break;
      case 'caesarCountdownStarted':
        this.handleCountdownStarted(event.data);
        break;
      case 'preCaesarState':
        this.handlePreCaesarState(event.data);
        break;
      case 'caesarNoSwitchAvailable':
        // Forward to plugin to handle state cleanup and popup closing
        this.ctrl.caesarPlugin?.handleNoSwitchAvailable(event.data);
        break;
      default:
        console.log('[Caesar] Unknown event type:', event.type);
      }
    } catch (e) {
      console.error('[Caesar][Error] processEvent failed:', e);
    }
  }

  private handleEventStart(data: any): void {
    try {
     console.log('[Caesar] Event start:', data);
    // Handle event start logic
    } catch (e) {
      console.error('[Caesar][Error] handleEventStart failed:', e);
    }
  }

  private handleEventCountdown(data: any): void {
    try {
     console.log('[Caesar] Event countdown:', data);
    // Handle countdown logic
    } catch (e) {
      console.error('[Caesar][Error] handleEventCountdown failed:', e);
    }
  }

  private handlePieceSwitched(data: any): void {
    try {
     console.log('[Caesar] Piece switched:', data);
    // Handle piece switch logic
    } catch (e) {
      console.error('[Caesar][Error] handlePieceSwitched failed:', e);
    }
  }

  private handleTokensUpdate(data: any): void {
    try {
    console.log('[Caesar] Tokens update:', data);
    // Handle tokens update logic
    } catch (e) {
      console.error('[Caesar][Error] handleTokensUpdate failed:', e);
    }
  }

  private handleCountdownStarted(data: any): void {
    try {
    console.log('[Caesar] Countdown started:', data);
    // Handle countdown started logic
    } catch (e) {
      console.error('[Caesar][Error] handleCountdownStarted failed:', e);
    }
  }

  private handlePreCaesarState(data: any): void {
    try {
    console.log('[Caesar] Pre-Caesar state:', data);
    // Handle pre-Caesar state logic
    } catch (e) {
      console.error('[Caesar][Error] handlePreCaesarState failed:', e);
    }
  }

} 