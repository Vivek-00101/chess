\#!/bin/bash

# Chess Server Stop Script
# This script stops all chess platform services

set -e

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Configuration
BASE_DIR="/home/vivek-kumar/new"
LOG_DIR="$BASE_DIR/logs"

echo -e "${BLUE}===========================================${NC}"
echo -e "${BLUE}    Chess Server Stop Script${NC}"
echo -e "${BLUE}===========================================${NC}"

# Function to stop a service by PID file
stop_service_by_pid() {
    local service_name=$1
    local pid_file="$LOG_DIR/$2.pid"
    
    if [ -f "$pid_file" ]; then
        local pid=$(cat "$pid_file")
        if ps -p "$pid" > /dev/null 2>&1; then
            echo -e "${YELLOW}Stopping $service_name (PID: $pid)...${NC}"
            kill "$pid" 2>/dev/null || true
            
            # Wait for process to stop
            local attempts=0
            while ps -p "$pid" > /dev/null 2>&1 && [ $attempts -lt 30 ]; do
                sleep 1
                attempts=$((attempts + 1))
            done
            
            if ps -p "$pid" > /dev/null 2>&1; then
                echo -e "${YELLOW}Force killing $service_name...${NC}"
                kill -9 "$pid" 2>/dev/null || true
            fi
            
            echo -e "${GREEN}✓ $service_name stopped${NC}"
        else
            echo -e "${YELLOW}$service_name was not running (stale PID file)${NC}"
        fi
        rm -f "$pid_file"
    else
        echo -e "${YELLOW}No PID file found for $service_name${NC}"
    fi
}

# Function to stop a service by process name
stop_service_by_name() {
    local service_name=$1
    local process_pattern=$2
    
    local pids=$(pgrep -f "$process_pattern" 2>/dev/null || true)
    if [ -n "$pids" ]; then
        echo -e "${YELLOW}Stopping $service_name...${NC}"
        pkill -f "$process_pattern" 2>/dev/null || true
        
        # Wait for processes to stop
        sleep 3
        
        # Force kill if still running
        local remaining_pids=$(pgrep -f "$process_pattern" 2>/dev/null || true)
        if [ -n "$remaining_pids" ]; then
            echo -e "${YELLOW}Force killing $service_name...${NC}"
            pkill -9 -f "$process_pattern" 2>/dev/null || true
        fi
        
        echo -e "${GREEN}✓ $service_name stopped${NC}"
    else
        echo -e "${YELLOW}$service_name was not running${NC}"
    fi
}

# Stop services in reverse order
echo -e "${BLUE}Stopping chess services...${NC}"

# 1. Stop Fishnet Client
echo -e "${YELLOW}1. Stopping Fishnet Client...${NC}"
stop_service_by_pid "Fishnet Client" "fishnet"
stop_service_by_name "Fishnet Client" "fishnet run"

# 2. Stop Lila-Fishnet (Fishnet Proxy)
echo -e "${YELLOW}2. Stopping Lila-Fishnet (Fishnet Proxy)...${NC}"
stop_service_by_pid "Lila-Fishnet" "lila-fishnet"
stop_service_by_name "Lila-Fishnet" "lila.fishnet.App"

# 3. Stop Lila-WS (WebSocket Service)
echo -e "${YELLOW}3. Stopping Lila-WS (WebSocket Service)...${NC}"
stop_service_by_pid "Lila-WS" "lila-ws"
stop_service_by_name "Lila-WS" "lila.ws.LilaWs"

# 4. Stop Lila (Main Backend)
echo -e "${YELLOW}4. Stopping Lila (Main Backend)...${NC}"
stop_service_by_pid "Lila" "lila"
stop_service_by_name "Lila" "lila.app.Lila"

# Additional cleanup - stop any remaining sbt processes
echo -e "${YELLOW}5. Cleaning up remaining processes...${NC}"
stop_service_by_name "SBT processes" "sbt"

# Clean up log files older than 7 days
if [ -d "$LOG_DIR" ]; then
    echo -e "${YELLOW}Cleaning up old log files...${NC}"
    find "$LOG_DIR" -name "*.log" -mtime +7 -delete 2>/dev/null || true
    echo -e "${GREEN}✓ Log cleanup completed${NC}"
fi

# Final status check
echo -e "${BLUE}===========================================${NC}"
echo -e "${BLUE}    Service Status Check${NC}"
echo -e "${BLUE}===========================================${NC}"

# Check ports
for port in 9663 9664 9665; do
    if netstat -tuln | grep -q ":$port "; then
        echo -e "${RED}✗ Port $port is still in use${NC}"
    else
        echo -e "${GREEN}✓ Port $port is free${NC}"
    fi
done

# Check for remaining processes
remaining_processes=""
if pgrep -f "lila.app.Lila" > /dev/null 2>&1; then
    remaining_processes="$remaining_processes Lila"
fi
if pgrep -f "lila.ws.LilaWs" > /dev/null 2>&1; then
    remaining_processes="$remaining_processes Lila-WS"
fi
if pgrep -f "lila.fishnet.App" > /dev/null 2>&1; then
    remaining_processes="$remaining_processes Lila-Fishnet"
fi
if pgrep -f "fishnet run" > /dev/null 2>&1; then
    remaining_processes="$remaining_processes Fishnet"
fi

if [ -n "$remaining_processes" ]; then
    echo -e "${RED}✗ Some processes are still running:$remaining_processes${NC}"
    echo -e "${YELLOW}You may need to run: sudo pkill -9 -f 'lila|fishnet'${NC}"
else
    echo -e "${GREEN}✓ All chess services have been stopped${NC}"
fi

echo -e "${BLUE}===========================================${NC}"
echo -e "${GREEN}Chess server shutdown complete!${NC}"
echo -e "${BLUE}===========================================${NC}" 
