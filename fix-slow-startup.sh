#!/bin/bash

# Fix Slow Startup Script
# This script kills stuck processes and restarts with optimized settings

set -e

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

echo -e "${BLUE}===========================================${NC}"
echo -e "${BLUE}    Fix Slow Startup Script${NC}"
echo -e "${BLUE}===========================================${NC}"
echo -e ""

# Function to kill stuck processes
kill_stuck_processes() {
    echo -e "${YELLOW}Killing stuck Java processes...${NC}"
    
    # Kill all Java processes
    pkill -f "java.*sbt" || true
    pkill -f "sbt.*run" || true
    
    # Wait a moment
    sleep 3
    
    # Force kill if still running
    pkill -9 -f "java.*sbt" || true
    pkill -9 -f "sbt.*run" || true
    
    echo -e "${GREEN}✓ Killed stuck processes${NC}"
}

# Function to clean up
cleanup() {
    echo -e "${YELLOW}Cleaning up...${NC}"
    
    # Remove any problematic files
    rm -rf /home/vivek-kumar/new/.bloop 2>/dev/null || true
    rm -rf /home/vivek-kumar/new/.idea 2>/dev/null || true
    rm -rf /home/vivek-kumar/new/.vscode 2>/dev/null || true
    
    # Clean SBT cache
    rm -rf ~/.sbt/1.0/staging 2>/dev/null || true
    
    echo -e "${GREEN}✓ Cleanup completed${NC}"
}

# Function to set optimized environment
set_optimized_env() {
    echo -e "${YELLOW}Setting optimized environment...${NC}"
    
    # Set optimized JVM options
    export SBT_OPTS="-Xms1g -Xmx2g -XX:+UseG1GC -XX:+UseStringDeduplication"
    export JAVA_OPTS="-Xms1g -Xmx2g -XX:+UseG1GC"
    
    # Set timeout for operations
    export SBT_LAUNCHER_OPTS="-Xms512m -Xmx1g"
    
    echo -e "${GREEN}✓ Environment optimized${NC}"
}

# Function to start with monitoring
start_with_monitoring() {
    echo -e "${YELLOW}Starting Lila with monitoring...${NC}"
    
    cd /home/vivek-kumar/new/lila
    
    # Start with timeout
    timeout 300 sbt run &
    SBT_PID=$!
    
    echo -e "${BLUE}Monitoring startup (timeout: 5 minutes)...${NC}"
    echo -e "${YELLOW}Press Ctrl+C to stop monitoring${NC}"
    echo -e ""
    
    # Monitor startup
    local start_time=$(date +%s)
    local timeout=300
    local elapsed=0
    
    while [ $elapsed -lt $timeout ]; do
        if netstat -tuln | grep -q ":9663 "; then
            local end_time=$(date +%s)
            local startup_time=$((end_time - start_time))
            echo -e "${GREEN}✓ Lila started successfully in ${startup_time} seconds${NC}"
            return 0
        fi
        
        if ! kill -0 $SBT_PID 2>/dev/null; then
            echo -e "${RED}✗ SBT process died unexpectedly${NC}"
            return 1
        fi
        
        sleep 5
        elapsed=$((elapsed + 5))
        echo -e "${YELLOW}Elapsed: ${elapsed}s - Waiting for startup...${NC}"
    done
    
    echo -e "${RED}✗ Startup timed out after ${timeout} seconds${NC}"
    kill $SBT_PID 2>/dev/null || true
    return 1
}

# Main function
main() {
    echo -e "${YELLOW}Starting fix process...${NC}"
    
    # Kill stuck processes
    kill_stuck_processes
    
    # Clean up
    cleanup
    
    # Set optimized environment
    set_optimized_env
    
    # Start with monitoring
    if start_with_monitoring; then
        echo -e "${GREEN}✓ Fix completed successfully!${NC}"
        echo -e "${BLUE}Your server should now start fast.${NC}"
    else
        echo -e "${RED}✗ Fix failed${NC}"
        echo -e "${YELLOW}Check the logs for more details.${NC}"
        exit 1
    fi
}

# Handle command line arguments
case "${1:-}" in
    "kill")
        kill_stuck_processes
        ;;
    "clean")
        cleanup
        ;;
    "monitor")
        start_with_monitoring
        ;;
    *)
        main
        ;;
esac 