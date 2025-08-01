#!/bin/bash

# Chess Server Status Check Script
# This script checks the status of all chess platform services

set -e

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
CYAN='\033[0;36m'
NC='\033[0m' # No Color

# Configuration
BASE_DIR="/home/vivek-kumar/new"
LOG_DIR="$BASE_DIR/logs"
SERVER_IP="104.197.64.144"

echo -e "${BLUE}===========================================${NC}"
echo -e "${BLUE}    Chess Server Status Check${NC}"
echo -e "${BLUE}===========================================${NC}"
echo ""

# Function to check if a service is running on a port
check_port_status() {
    local port=$1
    local service_name=$2
    
    if netstat -tuln 2>/dev/null | grep -q ":$port "; then
        echo -e "${GREEN}✓ $service_name (Port $port): RUNNING${NC}"
        return 0
    else
        echo -e "${RED}✗ $service_name (Port $port): NOT RUNNING${NC}"
        return 1
    fi
}

# Function to check process status
check_process_status() {
    local process_pattern=$1
    local service_name=$2
    
    local pids=$(pgrep -f "$process_pattern" 2>/dev/null || true)
    if [ -n "$pids" ]; then
        local pid_count=$(echo "$pids" | wc -l)
        echo -e "${GREEN}✓ $service_name: RUNNING (PIDs: $pids)${NC}"
        return 0
    else
        echo -e "${RED}✗ $service_name: NOT RUNNING${NC}"
        return 1
    fi
}

# Function to test HTTP endpoint
test_http_endpoint() {
    local url=$1
    local service_name=$2
    local expected_status=${3:-200}
    
    local response=$(timeout 3 curl -s -w "%{http_code}" -o /dev/null --connect-timeout 2 --max-time 3 "$url" 2>/dev/null || echo "000")
    
    # Accept multiple valid responses for web services
    case "$response" in
        200|301|302|403|404)
            echo -e "${GREEN}✓ $service_name HTTP: RESPONDING ($response)${NC}"
            return 0
            ;;
        000)
            echo -e "${RED}✗ $service_name HTTP: CONNECTION FAILED${NC}"
            return 1
            ;;
        *)
            echo -e "${YELLOW}⚠ $service_name HTTP: UNEXPECTED RESPONSE ($response)${NC}"
            return 1
            ;;
    esac
}

# Function to check log file
check_log_status() {
    local log_file="$LOG_DIR/$1.log"
    local service_name=$2
    
    if [ -f "$log_file" ]; then
        local size=$(stat -f%z "$log_file" 2>/dev/null || stat -c%s "$log_file" 2>/dev/null || echo "0")
        local modified=$(stat -f%Sm "$log_file" 2>/dev/null || stat -c%y "$log_file" 2>/dev/null || echo "unknown")
        echo -e "${CYAN}📄 $service_name Log: $log_file (${size} bytes, modified: ${modified})${NC}"
        
        # Show last few lines if there are errors
        if grep -q -i "error\|exception\|failed" "$log_file" 2>/dev/null; then
            echo -e "${YELLOW}   ⚠ Recent errors found in log file${NC}"
        fi
    else
        echo -e "${YELLOW}📄 $service_name Log: NOT FOUND${NC}"
    fi
}

# Check prerequisites
echo -e "${CYAN}🔍 Checking Prerequisites...${NC}"
echo ""

# Redis
check_port_status 6379 "Redis"

# MongoDB  
if pgrep mongod > /dev/null 2>&1; then
    echo -e "${GREEN}✓ MongoDB: RUNNING${NC}"
else
    echo -e "${RED}✗ MongoDB: NOT RUNNING${NC}"
fi

echo ""

# Check main services
echo -e "${CYAN}🚀 Checking Chess Services...${NC}"
echo ""

# 1. Lila (Main Backend)
echo -e "${YELLOW}1. Lila (Main Backend)${NC}"
check_port_status 9663 "Lila"
check_process_status "lila.sh run" "Lila Process"
test_http_endpoint "http://localhost:9663" "Lila (Local)"
test_http_endpoint "http://$SERVER_IP:9663" "Lila (External)"
check_log_status "lila" "Lila"
echo ""

# 2. Lila-WS (WebSocket Service)
echo -e "${YELLOW}2. Lila-WS (WebSocket Service)${NC}"
check_port_status 9664 "Lila-WS"
check_process_status "lila-ws.sh run" "Lila-WS Process"
test_http_endpoint "http://localhost:9664" "Lila-WS (Local)"  # WebSocket endpoints typically return 403 for HTTP GET
test_http_endpoint "http://$SERVER_IP:9664" "Lila-WS (External)"
check_log_status "lila-ws" "Lila-WS"
echo ""

# 3. Lila-Fishnet (Fishnet Proxy)
echo -e "${YELLOW}3. Lila-Fishnet (Fishnet Proxy)${NC}"
check_port_status 9665 "Lila-Fishnet"
check_process_status "lila-fishnet.sh run" "Lila-Fishnet Process"
test_http_endpoint "http://localhost:9665" "Lila-Fishnet (Local)"
test_http_endpoint "http://$SERVER_IP:9665" "Lila-Fishnet (External)"
check_log_status "lila-fishnet" "Lila-Fishnet"
echo ""

# 4. Fishnet Client
echo -e "${YELLOW}4. Fishnet Client${NC}"
check_process_status "fishnet run" "Fishnet Client"
check_log_status "fishnet" "Fishnet Client"
echo ""

# System resources
echo -e "${CYAN}💻 System Resources...${NC}"
echo ""

# Memory usage
memory_info=$(free -h | grep Mem)
echo -e "${CYAN}🧠 Memory: $memory_info${NC}"

# Disk space
disk_info=$(df -h "$BASE_DIR" | tail -1)
echo -e "${CYAN}💾 Disk: $disk_info${NC}"

# Load average
load_avg=$(uptime | awk -F'load average:' '{print $2}')
echo -e "${CYAN}⚡ Load Average:$load_avg${NC}"

echo ""

# Network connections
echo -e "${CYAN}🌐 Network Connections...${NC}"
echo ""
echo -e "${CYAN}Active connections on chess ports:${NC}"
for port in 6379 9663 9664 9665; do
    connections=$(netstat -an 2>/dev/null | grep ":$port" | wc -l)
    echo -e "${CYAN}   Port $port: $connections connections${NC}"
done

echo ""

# Summary
echo -e "${BLUE}===========================================${NC}"
echo -e "${BLUE}    Overall Status Summary${NC}"
echo -e "${BLUE}===========================================${NC}"
echo ""

# Count running services
running_services=0
total_services=4

# Check each service
if netstat -tuln 2>/dev/null | grep -q ":9663 "; then
    running_services=$((running_services + 1))
fi
if netstat -tuln 2>/dev/null | grep -q ":9664 "; then
    running_services=$((running_services + 1))
fi
if netstat -tuln 2>/dev/null | grep -q ":9665 "; then
    running_services=$((running_services + 1))
fi
if pgrep -f "fishnet run" > /dev/null 2>&1; then
    running_services=$((running_services + 1))
fi

if [ $running_services -eq $total_services ]; then
    echo -e "${GREEN}🎉 ALL SERVICES RUNNING ($running_services/$total_services)${NC}"
    echo -e "${GREEN}✅ Chess server is fully operational!${NC}"
    echo -e "${YELLOW}🌐 Access your chess server at: http://$SERVER_IP:9663${NC}"
elif [ $running_services -gt 0 ]; then
    echo -e "${YELLOW}⚠️  PARTIAL SERVICE ($running_services/$total_services services running)${NC}"
    echo -e "${YELLOW}🔧 Some services may need to be started${NC}"
    echo -e "${YELLOW}💡 Run: ./start-chess-server.sh to start missing services${NC}"
else
    echo -e "${RED}❌ NO SERVICES RUNNING (0/$total_services)${NC}"
    echo -e "${RED}🚀 Run: ./start-chess-server.sh to start all services${NC}"
fi

echo ""
echo -e "${CYAN}📋 Available Commands:${NC}"
echo -e "${CYAN}   ./start-chess-server.sh  - Start all services${NC}"
echo -e "${CYAN}   ./stop-chess-server.sh   - Stop all services${NC}"
echo -e "${CYAN}   ./check-chess-server.sh  - Check service status${NC}"
echo ""
echo -e "${BLUE}===========================================${NC}" 
