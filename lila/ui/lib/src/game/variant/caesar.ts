import { Api } from 'chessground/api';
import { Key } from 'chessground/types';

export function initCaesarVariant(ground: Api, fen: string): void {
  console.log('[Caesar] Initializing Caesar variant');
  console.log('[Caesar] Initial FEN:', fen);
  console.log('[Caesar] Initial board state:', ground.state.pieces);
  
  // Set up event listeners to log moves and changes
  ground.set({
    events: {
      move: (from: Key, to: Key) => {
        console.log(`[Caesar] Move made: ${from} to ${to}`);
        console.log('[Caesar] Board state after move:', ground.state.pieces);
      },
      change: () => {
        console.log('[Caesar] Board state changed');
        console.log('[Caesar] New board state:', ground.state.pieces);
      }
    }
  });
}

export function handleCaesarColorChange(square: Key, piece: { role: string; color: 'white' | 'black' }): void {
  console.log(`[Caesar] ===== HANDLING COLOR CHANGE =====`);
  console.log(`[Caesar] Target square: ${square}`);
  console.log(`[Caesar] Current piece: ${piece.color}${piece.role}`);
  
  // The color change will now be handled by the backend and sent via board updates
  // No need to manually manipulate DOM elements
  
  console.log('[Caesar] ===== COLOR CHANGE HANDLED BY BACKEND =====');
}

export function logCaesarState(ground: Api): void {
  const state = ground.state;
  console.log('[Caesar] Current game state:', {
    pieces: state.pieces,
    turnColor: state.turnColor,
    timestamp: new Date().toISOString()
  });
}

// Add periodic state logging for debugging
export function startCaesarLogging(ground: Api): void {
  console.log('[Caesar] Starting periodic state logging');
  setInterval(() => {
    logCaesarState(ground);
  }, 5000); // Log every 5 seconds
} 
