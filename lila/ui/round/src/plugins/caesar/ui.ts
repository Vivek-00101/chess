import { h, VNode } from 'snabbdom';
import { Color, Key } from 'chessground/types';
import { CaesarStateManager } from './state';

export interface TokenListProps {
  color: Color;
  usedTokens: number[]; // 0 = unused, >0 = order used
  isTokenClickable: (idx: number) => boolean;
  onTokenClick: (idx: number) => void;
  tokenCount: number;
  isMyTokens: boolean;
  isMyTurn: boolean;
  switchType?: 'SingleSideSwitch' | 'DoubleSideSwitch';
  playerColor: Color;
  pieceColorBeingSwitched: Color | null;
  tokenTurnActive: boolean;
  countdown: number;
  stateManager: CaesarStateManager;
}

export function renderTokenList({
  color,
  usedTokens,
  isTokenClickable,
  onTokenClick,
  tokenCount,
  isMyTokens,
  isMyTurn,
  switchType = 'SingleSideSwitch',
  playerColor,
  pieceColorBeingSwitched,
  tokenTurnActive,
  countdown,
  stateManager
}: TokenListProps, uiRenderer?: CaesarUIRenderer): VNode {
  try {
    // Log every token render
    usedTokens.forEach((order, idx) => {
      try {
        const wasClicked = order > 0;
        const canClick = isTokenClickable(idx);
        console.log('[Caesar] Token render', { idx, wasClicked, canClick, order, color, isMyTokens, isMyTurn, switchType, playerColor, pieceColorBeingSwitched, tokenTurnActive, countdown });
      } catch (e) {
        console.error('[Caesar][Error] Token render logging failed:', e);
      }
    });

    return h('div.token-list', {
      class: {
        'my-tokens': isMyTokens,
        [`${color}-tokens`]: true,
        'turn-active': isMyTurn,
        'countdown-active': tokenTurnActive && countdown > 0 && isMyTokens
      }
    }, [
      h('div.token-header', [
        h('span.token-color', `${color.charAt(0).toUpperCase() + color.slice(1)} Tokens`),
        h('span.token-count', `(${tokenCount}/3)`),
        isMyTokens ? h('span.turn-indicator', {
          class: {
            'my-turn': isMyTurn,
            'not-my-turn': !isMyTurn
          }
        }, isMyTurn ? '● YOUR PIECE BEING SWITCHED' : '○ WAITING') : h('span.turn-indicator', {
          class: { 'not-my-turn': true }
        }, '○ WAITING')
      ]),
      h('div.token-display',
        Array(3).fill(0).map((_, i) => {
          try {
            const wasClicked = usedTokens[i] > 0;
            const canClick = isTokenClickable(i);
            const isDisabled = uiRenderer?.isTokenButtonDisabled
              ? uiRenderer.isTokenButtonDisabled(color, i)
              : false;
            return h('div.token-container', [
              h('div.token', {
                key: `${color}-${i}`,
                class: {
                  'available': !wasClicked,
                  'used': wasClicked,
                  'clickable': canClick && !isDisabled,
                  'disabled': (!canClick && isMyTokens) || isDisabled
                },
                style: {
                  'pointer-events': isDisabled ? 'none' : 'auto',
                  'cursor': canClick && !isDisabled ? 'pointer' : 'default',
                  'user-select': 'none',
                  'touch-action': 'manipulation'
                },
                attrs: {
                  title: canClick && !isDisabled ? 'Click to use token and prevent piece switch' :
                    !isMyTurn ? 'Wait for your turn' :
                    wasClicked ? 'Token already used' :
                    tokenCount === 0 ? 'No tokens available' :
                    isDisabled ? 'Token recently used' :
                    'Token not available',
                  'data-token-color': color,
                  'data-token-index': i.toString(),
                  'data-can-click': (!isDisabled && canClick).toString()
                },
                on: {
                  click: (event: Event) => {
                    console.log('[Caesar] VDOM TOKEN CLICK', { i, color, event });
                    try {
                      // Prevent default and stop propagation
                      event.preventDefault();
                      event.stopPropagation();
                      
                      // Always recompute canClick using the latest state
                      const switchState = stateManager.getSwitchState();
                      const usedTokensLatest = stateManager.getTokens(color).map((t: any) => t.clickOrder || 0);
                      const playerColorLatest = (window as any).lichess?.data?.player?.color || 'white';
                      const isMyTokensLatest = color === playerColorLatest;
                      const switchTypeLatest = stateManager.getData().switchSubType || 'SingleSideSwitch';
                      let canClickLatest = false;
                      if (switchTypeLatest === 'DoubleSideSwitch') {
                        canClickLatest = switchState.active && switchState.countdown > 0 && isMyTokensLatest && usedTokensLatest[i] === 0 && usedTokensLatest.filter(u => u === 0).length > 0;
                      } else {
                        canClickLatest = switchState.active && switchState.countdown > 0 && switchState.pieceColorBeingSwitched !== null && color === switchState.pieceColorBeingSwitched && usedTokensLatest[i] === 0 && usedTokensLatest.filter(u => u === 0).length > 0;
                      }
                      console.log('[Caesar] VDOM TOKEN CLICK (canClick recomputed)', { i, color, canClick: canClickLatest, event });
                      
                      if (canClickLatest) {
                        console.log('[Caesar] VDOM handler: sending token usage event for', color, 'at index', i);
                        
                        // IMMEDIATE VISUAL FEEDBACK - CRITICAL FIX
                        const tokenElement = event.target as HTMLElement;
                        if (tokenElement) {
                          // Find the actual token element (might be a child)
                          const closestToken = tokenElement.closest('.token');
                          const actualTokenElement = (closestToken as HTMLElement) || tokenElement;
                          
                          if (actualTokenElement) {
                            // Add immediate fade effect
                            actualTokenElement.style.opacity = '0.3';
                            actualTokenElement.style.pointerEvents = 'none';
                            actualTokenElement.classList.add('token-clicked', 'token-used-animate');
                            
                            // Change background to indicate used state
                            actualTokenElement.style.background = 'linear-gradient(135deg, #666, #555)';
                            actualTokenElement.style.borderColor = '#666';
                            actualTokenElement.style.color = '#ccc';
                            
                            // Remove animation after 500ms but keep the faded state
                            setTimeout(() => {
                              try {
                                actualTokenElement.classList.remove('token-used-animate');
                                // Keep the faded state for used tokens
                                actualTokenElement.style.opacity = '0.6';
                              } catch (e) {
                                console.error('[Caesar][Error] Removing token animation failed:', e);
                              }
                            }, 500);
                            
                            console.log('[Caesar] Applied visual feedback to token:', actualTokenElement);
                          }
                        }
                        
                        // Call the token usage handler
                        onTokenClick(i);
                      } else {
                        console.log('[Caesar] VDOM handler: token not clickable at click time', { i, color });
                      }
                    } catch (e) {
                      console.error('[Caesar][Error] Token onClick handler failed:', e);
                    }
                  },
                  mousedown: (event: Event) => {
                    try {
                      event.preventDefault();
                    } catch (e) {
                      console.error('[Caesar][Error] Token mousedown handler failed:', e);
                    }
                  },
                  mouseup: (event: Event) => {
                    try {
                      event.preventDefault();
                    } catch (e) {
                      console.error('[Caesar][Error] Token mouseup handler failed:', e);
                    }
                  }
                },
                hook: {
                  insert: (vnode: any) => {
                    try {
                      const element = vnode.elm as HTMLElement;
                      if (element) {
                        element.addEventListener('click', () => {
                          console.log('[Caesar][DOM] Direct DOM click handler fired for', element);
                        });
                      }
                    } catch (e) {
                      console.error('[Caesar][Error] Token insert hook failed:', e);
                    }
                  },
                  destroy: (vnode: any) => {
                    try {
                      const element = vnode.elm as HTMLElement;
                      if (element && (element as any)._caesarClickHandler) {
                        element.removeEventListener('click', (element as any)._caesarClickHandler);
                        element.removeEventListener('touchend', (element as any)._caesarClickHandler);
                        delete (element as any)._caesarClickHandler;
                      }
                    } catch (e) {
                      console.error('[Caesar][Error] Token destroy hook failed:', e);
                    }
                  }
                }
              }, [
                h('span.token-index', `${i + 1}`),
                wasClicked ? h('span.token-used', '✓') : null
              ])
            ]);
          } catch (e) {
            console.error('[Caesar][Error] Token rendering failed for index', i, ':', e);
            return h('div.token-container', 'Error');
          }
        })
      )
    ]);
  } catch (e) {
    console.error('[Caesar][Error] renderTokenList failed:', e);
    return h('div.token-list.error', 'Error rendering tokens');
  }
}

export class CaesarUIRenderer {
  private stateManager: CaesarStateManager;
  private onTokenClickCallback?: (color: Color, index: number) => void;
  private onInitiateSwitchCallback?: (color: Color) => void;
  private disabledTokens: Map<Color, Set<number>> = new Map();

  constructor(stateManager: CaesarStateManager) {
      this.stateManager = stateManager;
    this.disabledTokens.set('white', new Set());
    this.disabledTokens.set('black', new Set());
  }

  disableTokenButton(color: Color, index: number): void {
    const set = this.disabledTokens.get(color) || new Set();
    set.add(index);
    this.disabledTokens.set(color, set);
    // Optionally trigger a re-render if needed
  }

  isTokenButtonDisabled(color: Color, index: number): boolean {
    return this.disabledTokens.get(color)?.has(index) || false;
  }

  // Set callbacks for event handling
  setTokenClickCallback(callback: (color: Color, index: number) => void): void {
    try {
      this.onTokenClickCallback = callback;
    } catch (e) {
      console.error('[Caesar][Error] setTokenClickCallback failed:', e);
    }
  }

  setInitiateSwitchCallback(callback: (color: Color) => void): void {
    try {
      this.onInitiateSwitchCallback = callback;
    } catch (e) {
      console.error('[Caesar][Error] setInitiateSwitchCallback failed:', e);
    }
  }

  // Main render method
  render(): VNode {
    try {
      const switchState = this.stateManager.getSwitchState();
      const data = this.stateManager.getData();

      return h('div.caesar-plugin', [
        this.renderCountdown(switchState),
        this.renderTokens(),
        this.renderSwitchButton(data)
      ]);
    } catch (e) {
      console.error('[Caesar][Error] CaesarUIRenderer.render failed:', e);
      return h('div.caesar-plugin.error', 'Error rendering Caesar plugin');
    }
  }

  // Render countdown timer
  private renderCountdown(switchState: any): VNode | null {
    try {
      if (!switchState.active || switchState.countdown <= 0) return null;

      const pieceColor = switchState.pieceColorBeingSwitched || 'unknown';
      const targetColor = pieceColor === 'white' ? 'black' : 'white';

      return h('div.caesar-countdown', {
        class: { active: switchState.countdown > 0 }
      }, [
        h('div.countdown-value', switchState.countdown.toString()),
        h('div.countdown-label', `${pieceColor.charAt(0).toUpperCase() + pieceColor.slice(1)} piece switching to ${targetColor}...`),
        h('div.countdown-message', 'Click your token to prevent the switch!')
      ]);
    } catch (e) {
      console.error('[Caesar][Error] renderCountdown failed:', e);
      return null;
    }
  }

  // isTokenClickable is only used for UX (button enable/disable), not for any state mutation or validation
  public isTokenClickable(
    idx: number,
    color: Color,
    pieceColorBeingSwitched: Color | null,
    tokenTurnActive: boolean,
    countdown: number,
    usedTokens: number[],
    isMyTokens: boolean,
    switchType: 'SingleSideSwitch' | 'DoubleSideSwitch'
  ): boolean {
    try {
      let canUse = false;
      if (switchType === 'DoubleSideSwitch') {
        canUse = tokenTurnActive && countdown > 0 && isMyTokens && usedTokens[idx] === 0 && usedTokens.filter(u => u === 0).length > 0;
      } else {
        canUse = tokenTurnActive && countdown > 0 && pieceColorBeingSwitched !== null && color === pieceColorBeingSwitched && usedTokens[idx] === 0 && usedTokens.filter(u => u === 0).length > 0;
      }
      return canUse;
    } catch (e) {
      console.error('[Caesar][Error] isTokenClickable failed:', e);
      return false;
    }
  }

  // Render all tokens for both colors in a new, modern style
  private renderTokens(): VNode {
    try {
      const whiteTokens = this.stateManager.getTokens('white');
      const blackTokens = this.stateManager.getTokens('black');
      const switchState = this.stateManager.getSwitchState();
      const whiteCount = this.stateManager.getTokenCount('white');
      const blackCount = this.stateManager.getTokenCount('black');
      const switchType = this.stateManager.getData().switchSubType || 'SingleSideSwitch';
      // TODO: Get playerColor from controller or context, not from CaesarData
      const playerColor: Color = (window as any).lichess?.data?.player?.color || 'white';
      const pieceColorBeingSwitched = switchState.pieceColorBeingSwitched;
      const tokenTurnActive = switchState.active;
      const countdown = switchState.countdown;

      // CRITICAL FIX: Create a single container with token-lists class for horizontal layout
      return h('div.caesar-tokens-modern', [
        h('div.token-lists', [
          renderTokenList({
            color: 'white',
            usedTokens: whiteTokens.map(t => t.clickOrder || 0),
            isTokenClickable: (idx) => this.isTokenClickable(
              idx,
              'white',
              pieceColorBeingSwitched,
              tokenTurnActive,
              countdown,
              whiteTokens.map(t => t.clickOrder || 0),
              playerColor === 'white',
              switchType
            ),
            onTokenClick: (idx) => {
              try {
                // Only send request to backend, do not update UI or state here
                this.onTokenClick('white', idx);
              } catch (e) {
                console.error('[Caesar][Error] White token click handler failed:', e);
              }
            },
            tokenCount: whiteCount,
            isMyTokens: playerColor === 'white',
            isMyTurn: false,
            switchType,
            playerColor,
            pieceColorBeingSwitched,
            tokenTurnActive,
            countdown,
            stateManager: this.stateManager
          }, this),
          renderTokenList({
            color: 'black',
            usedTokens: blackTokens.map(t => t.clickOrder || 0),
            isTokenClickable: (idx) => this.isTokenClickable(
              idx,
              'black',
              pieceColorBeingSwitched,
              tokenTurnActive,
              countdown,
              blackTokens.map(t => t.clickOrder || 0),
              playerColor === 'black',
              switchType
            ),
            onTokenClick: (idx) => {
              try {
                // Only send request to backend, do not update UI or state here
                this.onTokenClick('black', idx);
              } catch (e) {
                console.error('[Caesar][Error] Black token click handler failed:', e);
              }
            },
            tokenCount: blackCount,
            isMyTokens: playerColor === 'black',
            isMyTurn: false,
            switchType,
            playerColor,
            pieceColorBeingSwitched,
            tokenTurnActive,
            countdown,
            stateManager: this.stateManager
          }, this)
        ])
      ]);
    } catch (e) {
      console.error('[Caesar][Error] renderTokens failed:', e);
      return h('div.caesar-tokens-modern.error', 'Error rendering tokens');
    }
  }

  // Render switch initiation button
  private renderSwitchButton(data: any): VNode | null {
    try {
      if (data.mode !== 'playerInitiated') return null;

      const playerColor = 'white'; // This should be determined by current player
      const canInitiate = this.canInitiateSwitch(playerColor);

      return h('div.caesar-switch-button', [
        h('button.initiate-switch', {
          class: { disabled: !canInitiate },
          on: {
            click: () => {
              try {
                if (canInitiate) {
                  this.onInitiateSwitch(playerColor);
                }
              } catch (e) {
                console.error('[Caesar][Error] Switch button click handler failed:', e);
              }
            }
          }
        }, 'Initiate Switch')
      ]);
    } catch (e) {
      console.error('[Caesar][Error] renderSwitchButton failed:', e);
      return null;
    }
  }

  // Render highlighted squares
  renderHighlights(squares: Key[], color: Color): VNode[] {
    try {
      return squares.map(square => 
        h('div.caesar-highlight', {
          class: { [square]: true, [color]: true },
          style: {
            position: 'absolute',
            width: '12.5%',
            height: '12.5%',
            backgroundColor: 'rgba(255, 255, 0, 0.3)',
            border: '2px solid yellow',
            pointerEvents: 'none',
            zIndex: '10'
          }
        }, [])
      );
    } catch (e) {
      console.error('[Caesar][Error] renderHighlights failed:', e);
      return [];
    }
  }

  // Event handlers (these will be connected to the main plugin)
  private onTokenClick(color: Color, index: number): void {
    try {
      console.log('[Caesar] UI token click handler fired:', color, index);
      if (this.onTokenClickCallback) {
        this.onTokenClickCallback(color, index);
      }
    } catch (e) {
      console.error('[Caesar][Error] onTokenClick failed:', e);
    }
  }

  private onInitiateSwitch(color: Color): void {
    try {
      console.log('[Caesar] Initiate switch clicked for:', color);
      if (this.onInitiateSwitchCallback) {
        this.onInitiateSwitchCallback(color);
      }
    } catch (e) {
      console.error('[Caesar][Error] onInitiateSwitch failed:', e);
    }
  }

  private canInitiateSwitch(color: Color): boolean {
    try {
      const data = this.stateManager.getData();
      return data.mode === 'playerInitiated' && 
             !data.playerInitiatedUsed.includes(color) &&
             this.stateManager.getTokenCount(color) > 0;
    } catch (e) {
      console.error('[Caesar][Error] canInitiateSwitch failed:', e);
      return false;
    }
  }

  // Utility methods for highlighting
  clearHighlights(): void {
    try {
      const highlights = document.querySelectorAll('.caesar-highlight');
      highlights.forEach(el => el.remove());
    } catch (e) {
      console.error('[Caesar][Error] clearHighlights failed:', e);
    }
  }

  applyHighlights(squares: Key[], color: Color): void {
    try {
      this.clearHighlights();
      // Apply new highlights
      squares.forEach(square => {
        try {
          const element = document.querySelector(`[data-key="${square}"]`);
          if (element) {
            element.classList.add('caesar-highlight', color);
          }
        } catch (e) {
          console.error('[Caesar][Error] Applying highlight for square', square, 'failed:', e);
        }
      });
    } catch (e) {
      console.error('[Caesar][Error] applyHighlights failed:', e);
    }
  }
} 