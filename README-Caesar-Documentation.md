# Caesar Chess Variant - Technical Documentation

## Table of Contents
1. [Overview](#overview)
2. [Architecture](#architecture)
3. [Core Components](#core-components)
4. [Game Mechanics](#game-mechanics)
5. [Technical Implementation](#technical-implementation)
6. [API Reference](#api-reference)
7. [Deployment Guide](#deployment-guide)
8. [Troubleshooting](#troubleshooting)

---

## Overview

### What is Caesar Chess?
Caesar is a custom chess variant that introduces dynamic piece switching during gameplay. Players can switch pieces between sides using strategic tokens, creating unique tactical opportunities.

### Key Features
- **Piece Switching**: Pieces can change color during the game
- **Token System**: Players have limited tokens to block switches
- **Multiple Switch Modes**: Move-based, time-based, player-initiated, and random
- **AI Integration**: Stockfish evaluation for balanced switches
- **Real-time Updates**: WebSocket communication for live gameplay

### Target Audience
- **Chess Players**: Looking for new strategic challenges
- **Game Developers**: Understanding variant implementation
- **System Administrators**: Deployment and maintenance
- **Technical Support**: Troubleshooting and debugging

---

## Architecture

### System Overview
The Caesar system consists of three main layers:

1. **Frontend Layer**: User interface built with React and TypeScript
2. **Backend Layer**: Game logic implemented in Scala
3. **External Services**: Stockfish chess engine for move evaluation

### Component Architecture
The system is divided into several key components:
- **UI Components**: Handle user interactions and display game state
- **Game Logic**: Manages chess rules and variant mechanics
- **Switch Service**: Evaluates and executes piece switches
- **WebSocket Handler**: Manages real-time communication
- **Evaluation Engine**: Uses Stockfish for move analysis

---

## Core Components

### 1. VariantCaesar.scala
**Purpose**: Main chess variant implementation
**Location**: `scalachess/core/src/main/scala/variant/VariantCaesar.scala`

**What it does**:
- Defines the Caesar chess variant rules
- Checks when it's time for a piece switch
- Manages piece switching between colors
- Identifies which pieces are eligible for switching
- Handles different switch modes (move-based, time-based, etc.)

**Key responsibilities**:
- Enforces game rules and timing
- Manages switch timing logic
- Validates piece eligibility
- Maintains game position state

### 2. CaesarSwitchService.scala
**Purpose**: Switch evaluation and execution
**Location**: `scalachess/core/src/main/scala/variant/CaesarSwitchService.scala`

**What it does**:
- Evaluates which pieces should be switched
- Calculates winning probabilities using Stockfish
- Executes single-side and double-side switches
- Manages switch timeouts and error handling
- Caches evaluation results for performance

**Key responsibilities**:
- Integrates with Stockfish chess engine
- Evaluates switch candidates
- Enforces probability thresholds
- Handles timeout scenarios

### 3. CaesarVariantCompanion.scala
**Purpose**: Data structures and state management
**Location**: `scalachess/core/src/main/scala/variant/CaesarVariantCompanion.scala`

**What it does**:
- Defines data structures for Caesar game state
- Manages token counts for both players
- Tracks switch history and timing
- Handles pending switch countdowns
- Validates game state integrity

**Key responsibilities**:
- Persists game state data
- Manages token system
- Tracks switch timing
- Validates data consistency

### 4. RoundAsyncActor.scala
**Purpose**: Real-time game management
**Location**: `lila/modules/round/src/main/RoundAsyncActor.scala`

**What it does**:
- Handles real-time WebSocket communication
- Processes token usage requests
- Manages switch countdown timers
- Prevents race conditions in token usage
- Sends live updates to players

**Key responsibilities**:
- Manages WebSocket connections
- Validates token usage
- Protects against race conditions
- Sends real-time updates

### 5. CaesarTypes.scala
**Purpose**: Type definitions and interfaces
**Location**: `scalachess/core/src/main/scala/variant/CaesarTypes.scala`

**What it does**:
- Defines data structures for switch results
- Creates interfaces for Stockfish integration
- Defines switch candidate structures
- Manages evaluation result types

**Key responsibilities**:
- Provides type safety
- Defines data contracts
- Manages external integrations

---

## Game Mechanics

### Switch Types

#### 1. Single-Side Switch
- **Description**: Switch one piece for one color
- **Process**: Evaluates all eligible pieces and selects the best candidate
- **Threshold**: Maximum 10% change in winning probability
- **Result**: One piece changes color

#### 2. Double-Side Switch
- **Description**: Switch one piece for each color sequentially
- **Process**: Switches White piece first, then Black piece on the modified position
- **Threshold**: Maximum 10% change in winning probability per piece
- **Result**: Two pieces change color

### Switch Modes

#### 1. Move-Based Switch
- **Description**: Switches triggered by move count
- **Timing**: First switch at move 10, then every 5 moves
- **Logic**: Tracks move count and triggers switches at specific intervals

#### 2. Time-Based Switch
- **Description**: Switches triggered by time intervals
- **Timing**: Switch every 15 seconds
- **Logic**: Uses system timestamps to track time intervals

#### 3. Player-Initiated Switch
- **Description**: Manual switches initiated by players
- **Limitation**: Once per game per player
- **Requirement**: Player must have tokens available

#### 4. Random-Based Switch
- **Description**: Random switches based on probability
- **Chance**: 10% chance after move 5
- **Logic**: Uses random number generation for unpredictability

### Token System

#### Token Allocation
- **Initial**: 3 tokens per player
- **Usage**: One token per switch attempt
- **Validation**: Must have tokens and active switch
- **Race Protection**: Only first token usage is processed

#### Token Usage Flow
1. Switch triggered and countdown starts
2. Players see countdown with token buttons enabled
3. Player clicks token and request sent to backend
4. Backend validates and consumes token, blocks switch
5. UI updates with reduced token count and disabled buttons

---

## Technical Implementation

### Data Flow Architecture

#### 1. Switch Trigger Flow
- Game move triggers switch check
- System evaluates if it's switch time
- Eligible pieces are identified
- Stockfish evaluates winning probabilities
- UI shows countdown to players

#### 2. Token Usage Flow
- Player clicks token button
- UI immediately disables button
- WebSocket sends request to backend
- Backend validates token usage
- Game state updates and switch is blocked

#### 3. Evaluation Flow
- Current position converted to chess notation
- Stockfish engine analyzes position
- Winning probability calculated
- Threshold check determines if switch is allowed

### Race Condition Protection

#### 1. Processing Lock
- Prevents multiple token requests from being processed simultaneously
- Ensures only one token usage is processed per switch attempt
- Maintains data consistency

#### 2. Duplicate Detection
- Tracks recent token requests to prevent duplicates
- Ignores requests that come too quickly after previous ones
- Prevents accidental double-clicks

#### 3. Frontend Protection
- UI immediately disables buttons after click
- Prevents multiple clicks from same player
- Provides immediate visual feedback

### Caching Strategy

#### 1. Evaluation Cache
- Stores Stockfish evaluation results
- Reduces repeated calculations
- Improves performance and response time

#### 2. Cache Management
- Automatic cleanup of old entries
- Size limits to prevent memory issues
- Time-based expiration for accuracy

---

## API Reference

### Switch Result Structure
Contains information about switch execution:
- Success status of the switch
- List of squares where pieces were switched
- Whether switch was blocked by token usage
- Reason for success or failure

### Switch Candidate Structure
Contains evaluation data for potential switches:
- Square location of the piece
- Piece type and color
- Winning probability before and after switch
- Change in winning probability
- Eligibility status

### Caesar Data Structure
Contains complete game state:
- Switch mode configuration
- Last switch timing information
- Token counts for both players
- History of switched pieces
- Pending switch countdown data
- Token usage tracking

### WebSocket Events

#### Outgoing Events
- **Switch Highlight**: Notifies players of active countdown
- **Token Update**: Sends current token counts and usage order
- **Switch Blocked**: Confirms when switch is blocked by token

#### Incoming Events
- **Token Usage**: Player request to use a token
- **Switch Initiation**: Player request to manually trigger switch

---

## Deployment Guide

### Prerequisites
- **Lichess Server**: Running Lichess instance
- **Stockfish Engine**: Stockfish binary available
- **Fishnet Client**: Configured fishnet client
- **WebSocket Support**: Enabled WebSocket connections

### Installation Steps

#### 1. Build Caesar Variant
- Navigate to scalachess directory
- Compile the variant using build tools
- Package the compiled code

#### 2. Configure Fishnet
- Install Stockfish chess engine
- Configure fishnet client for Caesar evaluation
- Set up evaluation workers

#### 3. Update Lichess Configuration
- Add Caesar variant to the variant list
- Enable Caesar-specific features
- Configure WebSocket handlers

#### 4. Configure WebSocket Handler
- Enable Caesar WebSocket events
- Set up event handlers for token usage
- Configure real-time communication

### Environment Variables
- **Stockfish Path**: Location of Stockfish binary
- **Fishnet Configuration**: API keys and worker settings
- **Caesar Settings**: Timeout and threshold values

### Monitoring and Logging
- Enable Caesar-specific logging
- Monitor switch events and token usage
- Track evaluation performance

---

## Troubleshooting

### Common Issues

#### 1. Switch Not Triggering
**Symptoms**: No switches occur during gameplay

**Diagnosis**:
- Check switch timing configuration
- Verify eligible piece rules
- Ensure Stockfish evaluation is working

**Solutions**:
- Verify switch mode configuration
- Check eligible piece rules
- Ensure Stockfish evaluation is working

#### 2. Token Usage Not Working
**Symptoms**: Token clicks don't block switches

**Diagnosis**:
- Check token count validation
- Verify active switch status
- Ensure correct player color

**Solutions**:
- Verify token count is greater than zero
- Check if switch is currently active
- Ensure correct player color is being used

#### 3. Stockfish Evaluation Failing
**Symptoms**: Switches fail with evaluation errors

**Diagnosis**:
- Check Stockfish binary path
- Verify fishnet client configuration
- Monitor system resources

**Solutions**:
- Verify Stockfish binary path is correct
- Check fishnet client configuration
- Ensure sufficient system resources are available

#### 4. Race Conditions
**Symptoms**: Multiple token usages processed

**Diagnosis**:
- Check processing lock functionality
- Verify duplicate detection timing
- Monitor frontend button disabling

**Solutions**:
- Verify processing lock is working correctly
- Check duplicate detection timing settings
- Ensure frontend immediately disables buttons

### Debug Commands

#### 1. Check Game State
- Log current Caesar data
- Monitor game state changes
- Track switch events

#### 2. Monitor Switch Events
- Track switch event types
- Monitor event timing
- Log event details

#### 3. Validate Token State
- Check token counts for both players
- Monitor token usage patterns
- Track click order data

### Performance Monitoring

#### 1. Evaluation Performance
- Monitor evaluation times
- Track Stockfish response times
- Log performance metrics

#### 2. Cache Performance
- Track cache hit rates
- Monitor cache size
- Log cache efficiency

#### 3. Memory Usage
- Monitor memory consumption
- Track cache memory usage
- Log memory metrics

---

## Future Enhancements

### Planned Features
- **Advanced Switch Modes**: Custom timing patterns
- **Tournament Support**: Caesar variant tournaments
- **Analytics**: Switch and token usage statistics
- **Mobile Support**: Optimized mobile interface

### Performance Optimizations
- **Parallel Evaluation**: Multiple Stockfish instances
- **Smart Caching**: Position-based cache optimization
- **WebSocket Compression**: Reduced bandwidth usage

### User Experience Improvements
- **Visual Indicators**: Better switch and token feedback
- **Tutorial Mode**: Interactive learning experience
- **Customization**: Player-configurable switch settings

---

## Support and Contact

### Technical Support
- **GitHub Issues**: Report bugs and feature requests
- **Documentation**: This document and inline code comments
- **Logs**: Check application logs for detailed error information

### Contributing
- **Code Style**: Follow Scala and TypeScript conventions
- **Testing**: Add unit tests for new features
- **Documentation**: Update this document for changes

### Resources
- **Lichess API**: https://lichess.org/api
- **Stockfish Documentation**: https://stockfishchess.org/
- **Scala Documentation**: https://docs.scala-lang.org/

---

**Version**: 1.0.0  
**Last Updated**: 2024  
**Maintainers**: Caesar Development Team  
**License**: MIT License

This documentation provides a comprehensive guide for understanding, implementing, and maintaining the Caesar chess variant system. For additional support, please refer to the inline code comments and GitHub repository. 