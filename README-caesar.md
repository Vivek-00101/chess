# Caesar Chess Variant Implementation

This document provides an overview of the implementation of the Caesar chess variant for Lichess.

## Overview

Caesar is a chess variant where pieces can switch allegiance (color) during gameplay according to specific trigger rules, eligibility constraints, and player-controlled token mechanics.

## Key Components

### Backend (Scala)

1. **Variant Definition**: 
   - `scalachess/core/src/main/scala/variant/VariantCaesar.scala` - Main variant implementation
   - Added to the variants list in `scalachess/core/src/main/scala/variant/Variant.scala`

2. **Game Logic**:
   - Switch eligibility rules implementation
   - Token system
   - Win probability evaluation
   - Handling edge cases

3. **WebSocket Protocol**:
   - `lila-ws/src/main/scala/ipc/CaesarEvents.scala` - WebSocket events specific to Caesar
   - `lila-ws/src/main/scala/CaesarHandler.scala` - Handler for Caesar events
   - Updated `lila-ws/src/main/scala/ipc/ClientOut.scala` for client messages
   - Updated `lila-ws/src/main/scala/actor/RoundClientActor.scala` to handle Caesar events

4. **Fishnet Integration**:
   - `lila-fishnet/app/src/main/scala/CaesarEval.scala` - Evaluation of win probability for switches
   - Updated `lila-fishnet/app/src/main/scala/Executor.scala` to support Caesar evaluations

### Frontend (TypeScript/CSS)

1. **UI Components**:
   - `lila/ui/round/src/caesarPlugin.ts` - Main plugin for Caesar variant
   - Added the plugin to `lila/ui/round/src/round.ts`
   - Updated `lila/ui/round/src/view/main.ts` to display the plugin

2. **Styling**:
   - `lila/ui/round/css/caesar.css` - CSS styles for the Caesar plugin

3. **Interface Updates**:
   - Updated `lila/ui/round/src/interfaces.ts` to include Caesar plugin
   - Updated `lila/ui/round/src/ctrl.ts` to handle Caesar-specific controller logic

## Key Features

1. **Switch Modes**:
   - Move-based: First at move 10, then every 5 moves
   - Time-based: Every 15 seconds
   - Player-initiated: Once per game per player
   - Random-based: Randomly within specific move ranges

2. **Token System**:
   - Each player starts with 3 tokens
   - Tokens can block switches
   - Visual display of available tokens
   - Token use countdown timer

3. **Eligibility Rules**:
   - Kings cannot switch
   - No switching from starting rank
   - No pawn switching on first, penultimate, or final rank
   - No promoted pawns
   - Cannot switch if within 2 squares of its own King
   - Cannot switch if it would result in a check
   - Piece that has already switched once cannot switch again

4. **Win Probability Constraint**:
   - Switch must not impact any player's winning probability by more than 10%
   - Evaluated using Fishnet integration

## How to Test

1. Start a new game with the Caesar variant
2. Observe the token UI display
3. When a switch is triggered, eligible pieces are highlighted
4. Use tokens to block switches
5. Use the "Initiate Switch" button in player-initiated mode

## Future Improvements

1. Implement more sophisticated win probability evaluation
2. Enhance the UI with animations for piece switching
3. Add variant-specific sound effects
4. Improve the FEN manipulation for more accurate evaluation

## Credits

This variant was implemented as specified in the requirements document `cursor.txt`. 