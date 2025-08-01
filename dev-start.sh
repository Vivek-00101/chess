#!/bin/bash

# Lila Development Mode Startup Script
# This script starts Lila in development mode with hot reloading

set -e

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Configuration
BASE_DIR="/home/vivek-kumar/new"
LILA_DIR="$BASE_DIR/lila"
LOG_DIR="$BASE_DIR/logs"

echo -e "${BLUE}===========================================${NC}"
echo -e "${BLUE}    Lila Development Mode Startup${NC}"
echo -e "${BLUE}===========================================${NC}"
echo -e ""
echo -e "${YELLOW}Features:${NC}"
echo -e "  ✅ Hot reloading - changes auto-reload"
echo -e "  ✅ Fast startup after first run"
echo -e "  ✅ Real-time compilation"
echo -e "  ✅ Development logging"
echo -e "  ✅ Logs saved to logs/lila-dev.log"
echo -e ""
echo -e "${YELLOW}Usage:${NC}"
echo -e "  ./dev-start.sh                    # Start in development mode"
echo -e "  ./dev-start.sh clean              # Clean and start fresh"
echo -e "  ./dev-start.sh compile            # Pre-compile only"
echo -e "  ./dev-start.sh logs               # View live logs"
echo -e ""

# Check if we're in the right directory
if [ ! -f "$LILA_DIR/build.sbt" ]; then
    echo -e "${RED}Error: build.sbt not found in $LILA_DIR${NC}"
    exit 1
fi

# Create log directory
mkdir -p "$LOG_DIR"

# Function to check if Lila is already running
check_lila_running() {
    if netstat -tuln | grep -q ":9663 "; then
        echo -e "${GREEN}✓ Lila is already running on port 9663${NC}"
        return 0
    else
        echo -e "${YELLOW}⚠ Lila is not running on port 9663${NC}"
        return 1
    fi
}

# Handle command line arguments
case "${1:-}" in
    "clean")
        echo -e "${YELLOW}Cleaning and starting fresh...${NC}"
        cd "$LILA_DIR"
        sbt clean
        echo -e "${GREEN}✓ Clean completed${NC}"
        echo -e "${YELLOW}Starting in development mode with logging...${NC}"
        echo -e "${BLUE}Logs will be saved to: $LOG_DIR/lila-dev.log${NC}"
        sbt -J-Xms2g -J-Xmx4g -J-XX:+UseG1GC ~run 2>&1 | tee "$LOG_DIR/lila-dev.log"
        ;;
    "compile")
        echo -e "${YELLOW}Pre-compiling Lila...${NC}"
        cd "$LILA_DIR"
        sbt compile
        echo -e "${GREEN}✓ Compilation completed${NC}"
        echo -e "${YELLOW}Starting in development mode with logging...${NC}"
        echo -e "${BLUE}Logs will be saved to: $LOG_DIR/lila-dev.log${NC}"
        sbt -J-Xms2g -J-Xmx4g -J-XX:+UseG1GC ~run 2>&1 | tee "$LOG_DIR/lila-dev.log"
        ;;
    "stop")
        echo -e "${YELLOW}Stopping Lila development server...${NC}"
        pkill -f "sbt.*run" || true
        echo -e "${GREEN}✓ Lila stopped${NC}"
        ;;
    "status")
        if check_lila_running; then
            echo -e "${GREEN}✓ Lila is running in development mode${NC}"
            echo -e "${BLUE}Log file: $LOG_DIR/lila-dev.log${NC}"
        else
            echo -e "${RED}✗ Lila is not running${NC}"
        fi
        ;;
    "logs")
        echo -e "${YELLOW}Viewing live Lila development logs...${NC}"
        echo -e "${BLUE}Press Ctrl+C to stop viewing logs${NC}"
        echo -e ""
        if [ -f "$LOG_DIR/lila-dev.log" ]; then
            tail -f "$LOG_DIR/lila-dev.log"
        else
            echo -e "${RED}No log file found. Start the server first.${NC}"
        fi
        ;;
    *)
        # Default: Start in development mode
        if check_lila_running; then
            echo -e "${YELLOW}Lila is already running. Use './dev-start.sh stop' to stop it first.${NC}"
            exit 0
        fi
        
        echo -e "${YELLOW}Starting Lila in development mode...${NC}"
        echo -e "${BLUE}This will enable hot reloading for development${NC}"
        echo -e "${BLUE}Logs will be saved to: $LOG_DIR/lila-dev.log${NC}"
        echo -e "${BLUE}Press Ctrl+C to stop the server${NC}"
        echo -e ""
        
        cd "$LILA_DIR"
        
        # Start with optimized JVM settings for development and save logs
        sbt -J-Xms2g -J-Xmx4g -J-XX:+UseG1GC ~run 2>&1 | tee "$LOG_DIR/lila-dev.log"
        ;;
esac 