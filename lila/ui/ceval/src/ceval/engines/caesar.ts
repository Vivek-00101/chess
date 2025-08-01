import { Api } from 'chessground/api';

export function initCaesar(ground: Api) {
  console.log('[Caesar] Caesar engine initialized - color changes handled by backend');
  
  // No longer need to implement client-side timer
  // The backend will handle all color changes and send updates via websocket
  
  // Optional: Add event listeners for debugging
  ground.set({
    events: {
      change: () => {
        console.log('[Caesar] Board state updated by backend');
      }
    }
  });
} 