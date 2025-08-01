import { Color, Key } from 'chessground/types';

// Core Caesar data structure
export interface CaesarData {
  mode: 'moveBasedSwitch' | 'timeBasedSwitch' | 'playerInitiated' | 'randomBasedSwitch';
  whiteTokens: number;
  blackTokens: number;
  whiteTokenClickedOrder: number[];
  blackTokenClickedOrder: number[];
  tokenClickOrder: number;
  playerInitiatedUsed: string[];
  switchSubType: 'SingleSideSwitch' | 'DoubleSideSwitch';
  switchColor?: Color;
  switchedPieces?: Key[];
}

// Token management
export interface CaesarToken {
  color: Color;
  index: number;
  used: boolean;
  clickOrder: number;
}

// Switch state
export interface SwitchState {
  active: boolean;
  countdown: number;
  switchColor: Color | null;
  pieceColorBeingSwitched: Color | null;
  highlightedSquares: Key[];
  selectedSquare: Key | null;
}

// WebSocket events
export interface CaesarEvent {
  type: 'caesar_event_start' | 'caesar_event_countdown' | 'caesarPieceSwitched' | 'caesarSwitchBlocked' | 'caesarTokens' | 'caesarCountdownStarted' | 'preCaesarState' | 'caesarNoSwitchAvailable';
  data: any;
}

// Plugin configuration
export interface CaesarConfig {
  countdownDuration: number;
  tokenUsageTimeout: number;
  eventDebounceTime: number;
}

// Movement state
export interface MovementState {
  originalMovableState: {
    color?: Color | 'both';
    dests?: Map<Key, Key[]>;
  } | null;
  locked: boolean;
} 