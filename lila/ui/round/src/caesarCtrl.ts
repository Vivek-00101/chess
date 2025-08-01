// import { RoundSocket } from './socket';
// import { RoundData } from './interfaces';

// export class CaesarController {
//   constructor(
//     readonly data: RoundData,
//     readonly socket: RoundSocket,
//     readonly redraw: () => void
//   ) {}

//   onTokenClick(tokenId: string): void {
//     if (this.data.game.variant.key === 'caesar') {
//       this.socket.send('caesarToken', {
//         gameId: this.data.game.id,
//         tokenId: tokenId
//       });
//     }
//   }
// } 