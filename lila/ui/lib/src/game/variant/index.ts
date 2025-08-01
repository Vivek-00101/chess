import { Api } from 'chessground/api';
import { initCaesarVariant } from './caesar';

export function initVariant(ground: Api, variant: string, fen: string): void {
  console.log(`[Variant] Initializing ${variant} variant`);
  
  switch (variant) {
    case 'caesar':
      initCaesarVariant(ground, fen);
      break;
    default:
      console.log(`[Variant] No special initialization needed for ${variant}`);
  }
} 