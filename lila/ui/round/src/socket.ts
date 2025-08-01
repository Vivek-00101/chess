import { type Simul, setOnGame, isPlayerTurn } from 'lib/game/game';
import { throttle } from 'lib/async';
import { reload as xhrReload } from './xhr';
import type RoundController from './ctrl';
import { defined } from 'lib';
import { domDialog } from 'lib/view/dialog';
import { pubsub } from 'lib/pubsub';
import { wsSign, wsVersion } from 'lib/socket';
import * as util from './util';
import type { TokenUsedData, CaesarToken, Game } from './interfaces';

export interface RoundSocket {
  send: SocketSend;
  handlers: SocketHandlers;
  moreTime(): void;
  outoftime(): void;
  berserk(): void;
  sendLoading(typ: string, data?: any): void;
  receive(typ: string, data: any): boolean;
  reload(o?: Incoming, isRetry?: boolean): void;
}

interface Incoming {
  t: string;
  d: any;
}

type Callback = (...args: any[]) => void;

function backoff(delay: number, factor: number, callback: Callback): Callback {
  let timer: number | undefined;
  let lastExec = 0;

  return function (this: any, ...args: any[]): void {
    const self: any = this;
    const elapsed = performance.now() - lastExec;

    const exec = () => {
      timer = undefined;
      lastExec = performance.now();
      delay *= factor;
      callback.apply(self, args);
    };

    if (timer) clearTimeout(timer);

    if (elapsed > delay) exec();
    else timer = setTimeout(exec, delay - elapsed);
  };
}

export function make(send: SocketSend, ctrl: RoundController): RoundSocket {
  wsSign(ctrl.sign);

  let caesarTokenJustUsed = false;

  // Enhanced send function with Caesar logging
  const enhancedSend = (typ: string, data?: any, opts?: any) => {
    if (typ.startsWith('caesar')) {
      console.log('[Caesar] === SENDING MESSAGE TO BACKEND ===');
      console.log('[Caesar] Message type:', typ);
      console.log('[Caesar] Message data:', data);
      console.log('[Caesar] Message opts:', opts);
    }
    
    // Check if send function is available
    if (typeof send !== 'function') {
      console.error('[Caesar] Socket send function is not available!', {
        sendType: typeof send,
        send: send,
        messageType: typ,
        messageData: data
      });
      return;
    }
    
    return send(typ, data, opts);
  };

  const reload = (o?: Incoming, isRetry?: boolean) => {
    // avoid reload if possible!
    if (o && o.t) {
      ctrl.setLoading(false);
      handlers[o.t]!(o.d);
    } else
      xhrReload(ctrl.data).then(data => {
        const version = wsVersion();
        if (version !== false && version > data.player.version) {
          // race condition! try to reload again
          if (isRetry) site.reload();
          // give up and reload the page
          else reload(o, true);
        } else ctrl.reload(data);
      }, site.reload);
  };

  const handlers: SocketHandlers = {
    takebackOffers(o: { white?: boolean; black?: boolean }) {
      ctrl.data.player.proposingTakeback = o[ctrl.data.player.color];
      const fromOp = (ctrl.data.opponent.proposingTakeback = o[ctrl.data.opponent.color]);
      if (fromOp) ctrl.opponentRequest('takeback', i18n.site.yourOpponentProposesATakeback);
      ctrl.redraw();
    },
    move: ctrl.apiMove,
    drop: ctrl.apiMove,
    fen(o: any) {
      // Handle FEN updates (like Caesar piece color changes)
      console.log('[Caesar] ===== FEN EVENT RECEIVED =====');
      console.log('[Caesar] Received FEN update:', JSON.stringify(o, null, 2));
      console.log('[Caesar] Current chessground state before update:', {
        pieces: Object.fromEntries(ctrl.chessground.state.pieces),
        turnColor: ctrl.chessground.state.turnColor
      });
      
      if (o.fen) {
        console.log('[Caesar] Updating chessground with new FEN:', o.fen);
        
        // Parse FEN to determine turn color (FEN format: board turn castling enpassant halfmove fullmove)
        const fenParts = o.fen.split(' ');
        const turnColor = fenParts.length > 1 && fenParts[1] === 'w' ? 'white' : 'black';
        
        console.log('[Caesar] Parsed FEN parts:', fenParts);
        console.log('[Caesar] Determined turn color:', turnColor);
        
        // Always update the board with the new FEN position, regardless of token usage
        ctrl.chessground.set({
          fen: o.fen,
          turnColor: turnColor,
          movable: {
            color: ctrl.isPlaying() ? ctrl.data.player.color : undefined,
            dests: ctrl.isPlaying() ? util.parsePossibleMoves(o.dests) : new Map(),
          },
          check: !!o.check,
        });
        
        // DEBUG: Log FEN and board state after update
        console.log('[Caesar][DEBUG] FEN after update:', o.fen);
        console.log('[Caesar][DEBUG] Turn color from FEN:', turnColor);
        console.log('[Caesar][DEBUG] Board state after update:', Object.fromEntries(ctrl.chessground.state.pieces));
        console.log('[Caesar][DEBUG] Chessground turn color after update:', ctrl.chessground.state.turnColor);
        
        // Force a full redraw of the board
        if (ctrl.chessground.redrawAll) ctrl.chessground.redrawAll();
        
        // Update game data if ply is available
        if (o.ply !== undefined) {
          ctrl.data.game.turns = o.ply;
        }
        ctrl.data.possibleMoves = ctrl.isPlaying() ? o.dests : undefined;
        
        // Play color change sound (only if not from token usage to avoid double sounds)
        if (!caesarTokenJustUsed) {
          site.sound.play('genericNotify');
          console.log('[Caesar] Played notification sound');
        }
        
        console.log('[Caesar] Calling redraw...');
        ctrl.redraw();
        console.log('[Caesar] ===== FEN UPDATE COMPLETE =====');
      } else {
        console.log('[Caesar] No FEN in fen event, skipping...');
      }
      
      // Reset the token usage flag after processing the FEN update
      caesarTokenJustUsed = false;
    },
    boardUpdate(o: any) {
      // Handle Caesar variant board updates (piece color changes)
      console.log('[Caesar] ===== BOARD UPDATE EVENT RECEIVED =====');
      console.log('[Caesar] Received board update:', JSON.stringify(o, null, 2));
      console.log('[Caesar] Available fields in boardUpdate:', Object.keys(o));
      console.log('[Caesar] Current chessground state before update:', {
        pieces: Object.fromEntries(ctrl.chessground.state.pieces),
        turnColor: ctrl.chessground.state.turnColor
      });
      
      if (o.fen) {
        console.log('[Caesar] Updating chessground with new FEN:', o.fen);
        
        // IMPORTANT: boardUpdate events contain board-only FEN without turn info
        // But they DO contain turn info in the state field
        // We need to construct a full FEN with the correct turn information
        const turnColor = o.color === 'white' ? 'white' : 'black';
        const fullFen = `${o.fen} ${turnColor === 'white' ? 'w' : 'b'} KQkq - 0 1`;
        
        console.log('[Caesar] Constructed full FEN with turn info:', fullFen);
        console.log('[Caesar] Turn color from state:', turnColor);
        
        // Update the board with the full FEN including turn information
        ctrl.chessground.set({
          fen: fullFen,
          turnColor: turnColor,
          movable: {
            color: ctrl.isPlaying() ? ctrl.data.player.color : undefined,
            dests: ctrl.isPlaying() ? util.parsePossibleMoves(o.dests) : new Map(),
          },
          check: !!o.check,
        });
        
        // DEBUG: Log FEN and board state after update
        console.log('[Caesar][DEBUG] Full FEN after update:', fullFen);
        console.log('[Caesar][DEBUG] Board state after update:', Object.fromEntries(ctrl.chessground.state.pieces));
        console.log('[Caesar][DEBUG] Turn color after update:', ctrl.chessground.state.turnColor);
        console.log('[Caesar][DEBUG] Movable configuration:', {
          color: ctrl.isPlaying() ? ctrl.data.player.color : undefined,
          dests: ctrl.isPlaying() ? Object.fromEntries(util.parsePossibleMoves(o.dests)) : new Map(),
          isPlaying: ctrl.isPlaying(),
          playerColor: ctrl.data.player.color
        });
        console.log('[Caesar][DEBUG] Chessground movable state:', ctrl.chessground.state.movable);
        
        // Force a full redraw of the board
        if (ctrl.chessground.redrawAll) ctrl.chessground.redrawAll();
        
        // Update game data
        ctrl.data.game.turns = o.ply;
        ctrl.data.possibleMoves = ctrl.isPlaying() ? o.dests : undefined;
        
        // Play color change sound (only if not from token usage to avoid double sounds)
        if (!caesarTokenJustUsed) {
          site.sound.play('genericNotify');
          console.log('[Caesar] Played notification sound');
        }
        
        console.log('[Caesar] Calling redraw...');
        ctrl.redraw();
        console.log('[Caesar] ===== BOARD UPDATE COMPLETE =====');
      } else {
        console.log('[Caesar] No FEN in board update, skipping...');
      }
      
      // Reset the token usage flag after processing the board update
      caesarTokenJustUsed = false;
    },
    reload,
    redirect: ctrl.setRedirecting,
    clockInc(o: { color: Color; time: number }) {
      if (ctrl.clock) {
        ctrl.clock.addTime(o.color, o.time);
        ctrl.redraw();
      }
    },
    cclock(o: { white: number; black: number }) {
      if (ctrl.corresClock) {
        ctrl.data.correspondence!.white = o.white;
        ctrl.data.correspondence!.black = o.black;
        ctrl.corresClock.update(o.white, o.black);
        ctrl.redraw();
      }
    },
    crowd(o: { white: boolean; black: boolean }) {
      (['white', 'black'] as const).forEach(c => {
        if (defined(o[c])) setOnGame(ctrl.data, c, o[c]);
      });
      ctrl.redraw();
    },
    endData: ctrl.endWithData,
    rematchOffer(by: Color) {
      ctrl.data.player.offeringRematch = by === ctrl.data.player.color;
      if ((ctrl.data.opponent.offeringRematch = by === ctrl.data.opponent.color))
        ctrl.opponentRequest('rematch', i18n.site.yourOpponentWantsToPlayANewGameWithYou);
      ctrl.redraw();
    },
    rematchTaken(nextId: string) {
      ctrl.data.game.rematch = nextId;
      if (!ctrl.data.player.spectator) ctrl.setLoading(true);
      else ctrl.redraw();
    },
    drawOffer(by?: Color) {
      if (ctrl.isPlaying()) {
        ctrl.data.player.offeringDraw = by === ctrl.data.player.color;
        const fromOp = (ctrl.data.opponent.offeringDraw = by === ctrl.data.opponent.color);
        if (fromOp) ctrl.opponentRequest('draw', i18n.site.yourOpponentOffersADraw);
      }
      if (by) {
        let ply = ctrl.lastPly();
        if ((by == 'white') == (ply % 2 == 0)) ply++;
        ctrl.data.game.drawOffers = (ctrl.data.game.drawOffers || []).concat([ply]);
      }
      ctrl.redraw();
    },
    berserk(color: Color) {
      ctrl.setBerserk(color);
    },
    gone: ctrl.setGone,
    goneIn: ctrl.setGone,
    checkCount(e: { white: number; black: number }) {
      ctrl.data.player.checks = ctrl.data.player.color == 'white' ? e.white : e.black;
      ctrl.data.opponent.checks = ctrl.data.opponent.color == 'white' ? e.white : e.black;
      ctrl.redraw();
    },
    simulPlayerMove(gameId: string) {
      if (
        ctrl.opts.userId &&
        ctrl.data.simul &&
        ctrl.opts.userId == ctrl.data.simul.hostId &&
        gameId !== ctrl.data.game.id &&
        ctrl.moveOn.get() &&
        !isPlayerTurn(ctrl.data)
      ) {
        ctrl.setRedirecting();
        site.sound.play('move');
        location.href = '/' + gameId;
      }
    },
    simulEnd(simul: Simul) {
      domDialog({
        htmlText:
          '<div><p>Simul complete!</p><br /><br />' +
          `<a class="button" href="/simul/${simul.id}">Back to ${simul.name} simul</a></div>`,
      });
    },
    caesarSwitchHighlight(data: any) {
      console.log('[Caesar] === CaesarSwitchHighlight event received ===');
      console.log('[Caesar] ⚠️ COMPLETELY IGNORING caesarSwitchHighlight event - wait for caesarCountdownStarted');
      console.log('[Caesar] Ignored data:', data);
      // CRITICAL FIX: Don't call plugin or redraw - this event contains timing/placeholder data
      // The real countdown will come from caesarCountdownStarted with proper square selection
    },
    caesarTokens(data: any) {
      console.log('[Caesar] === CaesarTokens event received ===');
      if (ctrl.data.game.variant.key === 'caesar' && ctrl.caesarPlugin) {
        ctrl.caesarPlugin.onMessage({ t: 'caesarTokens', d: data });
      }
      ctrl.redraw();
    },
    caesarPieceSwitched(data: any) {
      console.log('[Caesar] === CaesarPieceSwitched event received ===');
      if (ctrl.data.game.variant.key === 'caesar' && ctrl.caesarPlugin) {
        ctrl.caesarPlugin.onMessage({ t: 'caesarPieceSwitched', d: data });
      }
      site.sound.play('move');
      ctrl.redraw();
    },
    caesarSwitchBlocked(data: any) {
      console.log('[Caesar] === CaesarSwitchBlocked event received ===');
      if (ctrl.data.game.variant.key === 'caesar' && ctrl.caesarPlugin) {
        ctrl.caesarPlugin.onMessage({ t: 'caesarSwitchBlocked', d: data });
      }
      // Could add a specific sound for blocking
      site.sound.play('move');
      ctrl.redraw();
    },
    caesarCountdownStarted(data: any) {
      console.log('[Caesar] === CaesarCountdownStarted event received ===');
      console.log('[Caesar] Countdown data:', data);
      if (ctrl.data.game.variant.key === 'caesar' && ctrl.caesarPlugin) {
        // Enhanced data with piece color information
        const enhancedData = {
          ...data,
          pieceColor: data.pieceColor || data.color // Ensure backward compatibility
        };
        ctrl.caesarPlugin.onMessage({ t: 'caesarCountdownStarted', d: enhancedData });
      }
      site.sound.play('lowtime');
      ctrl.redraw();
    },
    caesarTimerSync(data: any) {
      console.log('[Caesar] === CaesarTimerSync event received ===');
      console.log('[Caesar] Timer sync data:', data);
      if (ctrl.data.game.variant.key === 'caesar' && ctrl.caesarPlugin) {
        ctrl.caesarPlugin.onMessage({ t: 'caesarTimerSync', d: data });
      }
      ctrl.redraw();
    },
    preCaesarState(data: any) {
      console.log('[Caesar] === PRE-CAESAR STATE EVENT RECEIVED ===');
      console.log('[Caesar] Pre-Caesar data:', data);
      if (ctrl.data.game.variant.key === 'caesar' && ctrl.caesarPlugin) {
        // Pass the pre-Caesar state to the plugin for immediate handling
        ctrl.caesarPlugin.onMessage({ t: 'preCaesarState', d: data });
      }
      // Play sound to indicate Caesar calculation is starting
      site.sound.play('notification');
      ctrl.redraw();
    },
    caesar(data: any) {
      console.log('[Caesar] === CaesarEvent received from backend ===');
      console.log('[Caesar] Event data:', data);
      if (ctrl.data.game.variant.key === 'caesar' && ctrl.caesarPlugin) {
        // Forward the caesar event to the plugin
        ctrl.caesarPlugin.onMessage({ t: 'caesar', d: data });
      }
      if (data && data.switchType) {
        site.sound.play('genericNotify');
      }
    },
    caesar_event_start(data: any) {
      console.log('[Caesar] === caesar_event_start event received ===');
      if (ctrl.data.game.variant.key === 'caesar' && ctrl.caesarPlugin) {
        ctrl.caesarPlugin.onMessage({ t: 'caesar_event_start', d: data });
      }
      ctrl.redraw();
    },
    caesar_event_countdown(data: any) {
      console.log('[Caesar] === caesar_event_countdown event received ===');
      if (ctrl.data.game.variant.key === 'caesar' && ctrl.caesarPlugin) {
        ctrl.caesarPlugin.onMessage({ t: 'caesar_event_countdown', d: data });
      }
      ctrl.redraw();
    },
    switch_complete(data: any) {
      console.log('[Caesar] === switch_complete event received ===');
      if (ctrl.data.game.variant.key === 'caesar' && ctrl.caesarPlugin) {
        ctrl.caesarPlugin.onMessage({ t: 'switch_complete', d: data });
      }
      ctrl.redraw();
    },
    token_used_no_switch(data: any) {
      console.log('[Caesar] === token_used_no_switch event received ===');
      if (ctrl.data.game.variant.key === 'caesar' && ctrl.caesarPlugin) {
        ctrl.caesarPlugin.onMessage({ t: 'token_used_no_switch', d: data });
      }
      // Stop clocks and prevent next boardUpdate from switching colors
      if (ctrl.clock) ctrl.clock.stopClock();
      caesarTokenJustUsed = true;
      ctrl.redraw();
    },
    caesarNoSwitchAvailable(data: any) {
      console.log('[Caesarv] === caesarNoSwitchAvailable SOCKET EVENT RECEIVED ===');
      console.log('[Caesarv] Raw socket data:', JSON.stringify(data, null, 2));
      console.log('[Caesarv] Game variant:', ctrl.data.game.variant.key);
      console.log('[Caesarv] Plugin exists:', !!ctrl.caesarPlugin);
      
      if (ctrl.data.game.variant.key === 'caesar' && ctrl.caesarPlugin) {
        console.log('[Caesarv] Calling plugin onMessage...');
        ctrl.caesarPlugin.onMessage({ t: 'caesarNoSwitchAvailable', d: data });
        console.log('[Caesarv] Plugin onMessage called successfully');
      } else {
        console.warn('[Caesarv] NOT calling plugin:', {
          isVariantCaesar: ctrl.data.game.variant.key === 'caesar',
          pluginExists: !!ctrl.caesarPlugin
        });
      }
      
      // Play a notification sound to indicate the event
      site.sound.play('notification');
      console.log('[Caesarv] Triggering redraw...');
      ctrl.redraw();
      console.log('[Caesarv] === caesarNoSwitchAvailable SOCKET HANDLER COMPLETE ===');
    },
    clockStop() {
      if (ctrl.clock) ctrl.clock.stopClock();
      caesarTokenJustUsed = true;
    },
    tokenUsed(d: TokenUsedData) {
      if (ctrl.data.game.variant.key === 'caesar') {
        const game = ctrl.data.game as Game;
        game.caesarTokens = game.caesarTokens?.filter((t: CaesarToken) => t.id !== d.token);
        ctrl.redraw();
      }
    },
  };

  pubsub.on('ab.rep', n => send('rep', { n }));

  const receive = (typ: string, data: any): boolean => {
    console.log('[Caesar] Socket message received:', { typ, data });
    
    if (handlers[typ]) {
      handlers[typ](data);
      return true;
    }
    return false;
  };

  return {
    send: enhancedSend,
    handlers,
    moreTime: throttle(300, () => enhancedSend('moretime')),
    outoftime: backoff(500, 1.1, () => enhancedSend('flag', ctrl.data.game.player)),
    berserk: throttle(200, () => enhancedSend('berserk', null, { ackable: true })),
    sendLoading(typ: string, data?: any) {
      ctrl.setLoading(true);
      enhancedSend(typ, data);
    },
    receive,
    reload,
  };
}
