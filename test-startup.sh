#!/bin/bash

# Lila Startup Speed Test Script
# This script tests the startup speed and diagnoses issues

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
echo -e "${BLUE}    Lila Startup Speed Test${NC}"
echo -e "${BLUE}===========================================${NC}"
echo -e ""

# Check prerequisites
echo -e "${YELLOW}Checking prerequisites...${NC}"

# Check if we're in the right directory
if [ ! -f "$LILA_DIR/build.sbt" ]; then
    echo -e "${RED}Error: build.sbt not found in $LILA_DIR${NC}"
    exit 1
fi

# Check Bloop configuration
echo -e "${YELLOW}Checking Bloop configuration...${NC}"
if [ -L "$BASE_DIR/.bloop" ]; then
    echo -e "${GREEN}✓ Bloop symlink exists${NC}"
else
    echo -e "${RED}✗ Bloop symlink missing${NC}"
fi

if [ -d "$LILA_DIR/.bloop" ]; then
    echo -e "${GREEN}✓ Bloop configuration exists in lila/.bloop${NC}"
else
    echo -e "${RED}✗ Bloop configuration missing${NC}"
fi

# Check if Lila is already running
echo -e "${YELLOW}Checking if Lila is already running...${NC}"
if netstat -tuln | grep -q ":9663 "; then
    echo -e "${GREEN}✓ Lila is already running on port 9663${NC}"
    echo -e "${YELLOW}Stopping existing Lila process...${NC}"
    pkill -f "sbt.*run" || true
    sleep 3
else
    echo -e "${YELLOW}⚠ Lila is not running on port 9663${NC}"
fi

# Check system resources
echo -e "${YELLOW}Checking system resources...${NC}"
echo -e "Memory: $(free -h | grep Mem | awk '{print $3"/"$2}')"
echo -e "Disk: $(df -h / | tail -1 | awk '{print $3"/"$2}')"

# Test startup speed
echo -e "${YELLOW}Testing Lila startup speed...${NC}"
echo -e "${BLUE}Starting timer...${NC}"

START_TIME=$(date +%s)

cd "$LILA_DIR"

# Start SBT with timeout and capture output
timeout 300 sbt -J-Xms2g -J-Xmx4g -J-XX:+UseG1GC "run" > "$LOG_DIR/startup-test.log" 2>&1 &
SBT_PID=$!

# Monitor startup progress
echo -e "${BLUE}Monitoring startup progress...${NC}"
echo -e "${YELLOW}Press Ctrl+C to stop the test${NC}"
echo -e ""

# Wait for startup or timeout
TIMEOUT=300  # 5 minutes
ELAPSED=0
while [ $ELAPSED -lt $TIMEOUT ]; do
    if netstat -tuln | grep -q ":9663 "; then
        END_TIME=$(date +%s)
        STARTUP_TIME=$((END_TIME - START_TIME))
        echo -e "${GREEN}✓ Lila started successfully in ${STARTUP_TIME} seconds${NC}"
        break
    fi
    
    if ! kill -0 $SBT_PID 2>/dev/null; then
        echo -e "${RED}✗ SBT process died unexpectedly${NC}"
        echo -e "${YELLOW}Check log file: $LOG_DIR/startup-test.log${NC}"
        exit 1
    fi
    
    sleep 5
    ELAPSED=$((ELAPSED + 5))
    echo -e "${YELLOW}Elapsed: ${ELAPSED}s - Waiting for startup...${NC}"
done

if [ $ELAPSED -ge $TIMEOUT ]; then
    echo -e "${RED}✗ Startup timed out after ${TIMEOUT} seconds${NC}"
    kill $SBT_PID 2>/dev/null || true
    echo -e "${YELLOW}Check log file: $LOG_DIR/startup-test.log${NC}"
    exit 1
fi

# Show startup log summary
echo -e "${BLUE}===========================================${NC}"
echo -e "${BLUE}    Startup Log Summary${NC}"
echo -e "${BLUE}===========================================${NC}"

echo -e "${YELLOW}Key startup events:${NC}"
grep -E "(boot|MongoDB|i18n|user|security)" "$LOG_DIR/startup-test.log" | tail -10

echo -e ""
echo -e "${GREEN}✓ Startup test completed successfully${NC}"
echo -e "${BLUE}Total startup time: ${STARTUP_TIME} seconds${NC}"
echo -e "${BLUE}Log file: $LOG_DIR/startup-test.log${NC}"

# Cleanup
echo -e "${YELLOW}Stopping test server...${NC}"
kill $SBT_PID 2>/dev/null || true
sleep 3

echo -e "${GREEN}✓ Test completed${NC}" 