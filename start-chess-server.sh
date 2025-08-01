#!/bin/bash

# Chess Server Startup Script
# This script starts all necessary services for the chess platform

set -e

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

# Configuration
BASE_DIR="/home/vivek-kumar/vivek"
LILA_DIR="$BASE_DIR/lila"
LILA_WS_DIR="$BASE_DIR/lila-ws"
LILA_FISHNET_DIR="$BASE_DIR/lila-fishnet"
FISHNET_DIR="$BASE_DIR/fishnet"

# Server IP Configuration
# Priority: 1. Command line argument, 2. Environment variable, 3. Auto-detect, 4. Default
if [ -n "$1" ]; then
    SERVER_IP="$1"
    echo -e "${GREEN}Using SERVER_IP from command line: $SERVER_IP${NC}"
elif [ -n "$CHESS_SERVER_IP" ]; then
    SERVER_IP="$CHESS_SERVER_IP"
    echo -e "${GREEN}Using SERVER_IP from environment: $SERVER_IP${NC}"
else
    # Try to auto-detect the server's external IP
    DETECTED_IP=$(curl -s ifconfig.me 2>/dev/null || curl -s ipinfo.io/ip 2>/dev/null || echo "")
    if [ -n "$DETECTED_IP" ]; then
        SERVER_IP="$DETECTED_IP"
        echo -e "${YELLOW}Auto-detected SERVER_IP: $SERVER_IP${NC}"
    else
        SERVER_IP="34.30.245.114"  # Default fallback
        echo -e "${YELLOW}Using default SERVER_IP: $SERVER_IP${NC}"
    fi
fi

echo -e "${BLUE}Server IP set to: $SERVER_IP${NC}"

# Log directory
LOG_DIR="$BASE_DIR/logs"
mkdir -p "$LOG_DIR"

echo -e "${BLUE}===========================================${NC}"
echo -e "${BLUE}    Chess Server Startup Script${NC}"
echo -e "${BLUE}===========================================${NC}"
echo -e ""
echo -e "${YELLOW}Usage:${NC}"
echo -e "  $0 [SERVER_IP]"
echo -e ""
echo -e "${YELLOW}Examples:${NC}"
echo -e "  $0                          # Auto-detect or use default IP"
echo -e "  $0 34.41.120.239           # Use specific IP address"
echo -e ""

# Function to check if a service is running on a port
check_port() {
    local port=$1
    local service_name=$2
    if netstat -tuln | grep -q ":$port "; then
        echo -e "${GREEN}✓ $service_name is already running on port $port${NC}"
        return 0
    else
        echo -e "${YELLOW}⚠ $service_name is not running on port $port${NC}"
        return 1
    fi
}

# Function to wait for a service to start
wait_for_service() {
    local port=$1
    local service_name=$2
    local max_attempts=60  # 2 minutes for Lila startup
    local attempt=1
    
    echo -e "${YELLOW}Waiting for $service_name to start on port $port...${NC}"
    
    while [ $attempt -le $max_attempts ]; do
        if netstat -tuln | grep -q ":$port "; then
            echo -e "${GREEN}✓ $service_name is running on port $port${NC}"
            return 0
        fi
        echo -e "${YELLOW}  Attempt $attempt/$max_attempts - waiting for $service_name...${NC}"
        sleep 2
        attempt=$((attempt + 1))
    done
    
    echo -e "${RED}✗ Failed to start $service_name after $max_attempts attempts${NC}"
    return 1
}

# Check prerequisites
echo -e "${BLUE}Checking prerequisites...${NC}"

# Check if Redis is running
if ! check_port 6379 "Redis"; then
    echo -e "${RED}Error: Redis is not running. Please start Redis first.${NC}"
    echo -e "${YELLOW}You can start Redis with: sudo systemctl start redis${NC}"
    exit 1
fi

# Check if MongoDB is running
if ! pgrep mongod > /dev/null; then
    echo -e "${RED}Error: MongoDB is not running. Please start MongoDB first.${NC}"
    echo -e "${YELLOW}You can start MongoDB with: sudo systemctl start mongod${NC}"
    exit 1
fi

echo -e "${GREEN}✓ Prerequisites check passed${NC}"

# Start services
echo -e "${BLUE}Starting chess services...${NC}"

# 1. Start Lila (Main Backend)
echo -e "${YELLOW}1. Starting Lila (Main Backend)...${NC}"
if check_port 9663 "Lila"; then
    echo -e "${GREEN}Lila is already running${NC}"
else
    echo -e "${YELLOW}Starting Lila...${NC}"
    cd "$LILA_DIR"
    nohup ./lila.sh run > "$LOG_DIR/lila.log" 2>&1 &
    echo $! > "$LOG_DIR/lila.pid"
    wait_for_service 9663 "Lila"
fi

# 2. Start Lila-WS (WebSocket Service)
echo -e "${YELLOW}2. Starting Lila-WS (WebSocket Service)...${NC}"
if check_port 9664 "Lila-WS"; then
    echo -e "${GREEN}Lila-WS is already running${NC}"
else
    echo -e "${YELLOW}Starting Lila-WS...${NC}"
    cd "$LILA_WS_DIR"
    nohup sbt run -Dcsrf.origin=http://$SERVER_IP:9663 > "$LOG_DIR/lila-ws.log" 2>&1 &
    echo $! > "$LOG_DIR/lila-ws.pid"
    wait_for_service 9664 "Lila-WS"
fi

# 3. Start Lila-Fishnet (Fishnet Proxy)
echo -e "${YELLOW}3. Starting Lila-Fishnet (Fishnet Proxy)...${NC}"
if check_port 9665 "Lila-Fishnet"; then
    echo -e "${GREEN}Lila-Fishnet is already running${NC}"
else
    echo -e "${YELLOW}Starting Lila-Fishnet...${NC}"
    cd "$LILA_FISHNET_DIR"
    nohup bash -c "REDIS_HOST=$SERVER_IP sbt app/run" > "$LOG_DIR/lila-fishnet.log" 2>&1 &
    echo $! > "$LOG_DIR/lila-fishnet.pid"
    wait_for_service 9665 "Lila-Fishnet"
fi

# 4. Start Fishnet Client
echo -e "${YELLOW}4. Starting Fishnet Client...${NC}"

# First, update fishnet configuration with the correct server IP
echo -e "${YELLOW}Updating fishnet configuration with server IP: $SERVER_IP${NC}"

# Update config.json
cat > "$FISHNET_DIR/config.json" << EOF
{
  "key": "local",
  "concurrency": 1,
  "url": "http://$SERVER_IP:9665"
}
EOF

# Update fishnet.ini
cat > "$FISHNET_DIR/fishnet.ini" << EOF
[fishnet]
systembacklog=0
cores=auto
userbacklog=0
endpoint=http://$SERVER_IP:9665/fishnet
key=local
EOF

echo -e "${GREEN}✓ Fishnet configuration updated with endpoint: http://$SERVER_IP:9665/fishnet${NC}"

if pgrep -f "fishnet run" > /dev/null; then
    echo -e "${YELLOW}Stopping existing fishnet client to restart with new configuration...${NC}"
    pkill -f "fishnet run" || true
    sleep 2
fi

echo -e "${YELLOW}Starting Fishnet client...${NC}"
cd "$FISHNET_DIR"
nohup ./fishnet run > "$LOG_DIR/fishnet.log" 2>&1 &
echo $! > "$LOG_DIR/fishnet.pid"
sleep 5
if pgrep -f "fishnet run" > /dev/null; then
    echo -e "${GREEN}✓ Fishnet client is running${NC}"
else
    echo -e "${RED}✗ Failed to start Fishnet client${NC}"
    echo -e "${YELLOW}Check log file: $LOG_DIR/fishnet.log${NC}"
fi

# Final status check
echo -e "${BLUE}===========================================${NC}"
echo -e "${BLUE}    Service Status Summary${NC}"
echo -e "${BLUE}===========================================${NC}"

check_port 9663 "Lila (Main Backend)"
check_port 9664 "Lila-WS (WebSocket)"
check_port 9665 "Lila-Fishnet (Proxy)"

if pgrep -f "fishnet run" > /dev/null; then
    echo -e "${GREEN}✓ Fishnet client is running${NC}"
else
    echo -e "${RED}✗ Fishnet client is not running${NC}"
fi

echo -e "${BLUE}===========================================${NC}"
echo -e "${GREEN}Chess server startup complete!${NC}"
echo -e "${YELLOW}Access your chess server at: http://$SERVER_IP:9663${NC}"
echo -e "${YELLOW}Log files are located in: $LOG_DIR${NC}"
echo -e "${BLUE}===========================================${NC}" 
