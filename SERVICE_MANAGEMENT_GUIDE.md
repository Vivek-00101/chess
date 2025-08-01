# 🎮 Chess Service Management Guide

## 🚀 Starting Services

### Option 1: Start All Services (Recommended)
```bash
./start-chess-services.sh
```
This script will start all required services automatically.

### Option 2: Start Individual Services
```bash
# Start lila (main server)
cd /home/vivek-kumar/new/lila && sbt run

# Start lila-fishnet (analysis service) 
cd /home/vivek-kumar/new/lila-fishnet && REDIS_HOST=34.70.3.58 sbt app/run

# Start fishnet client (Stockfish engine)
cd /home/vivek-kumar/new/fishnet && source "$HOME/.cargo/env" && cargo run --release -- --endpoint http://34.70.3.58:9665/
```

## 🛑 Stopping Services

### Stop All Services
```bash
./stop-chess-services.sh
```

### Force Stop (if normal stop doesn't work)
```bash
pkill -9 -f sbt && pkill -9 -f cargo && pkill -9 -f fishnet
```

## 🔍 Checking Service Status

### Quick Status Check
```bash
./check-computer-ready.sh
```

### Detailed Status with Process Info
```bash
./show-running-services.sh
```

### Manual Port Check
```bash
lsof -i :9663  # lila
lsof -i :9665  # lila-fishnet
lsof -i :9664  # lila-ws (optional)
```

## 📊 Service Overview

| Service | Port | Purpose | Required for Computer Play |
|---------|------|---------|----------------------------|
| **lila** | 9663 | Main chess server | ✅ YES |
| **lila-fishnet** | 9665 | Analysis service | ✅ YES |
| **fishnet client** | - | Stockfish engine | ✅ YES |
| **lila-ws** | 9664 | WebSocket server | ⚠️ Optional (for real-time features) |

## 🎯 Current Status

Run `./show-running-services.sh` to see:
- ✅ **lila-fishnet**: Running on port 9665
- ❌ **lila**: Not running (port 9663 not responding)
- 🔨 **fishnet client**: Currently compiling (will take 5-10 minutes)

## 🐛 Troubleshooting

### Problem: "Port already in use"
```bash
# Find what's using the port
lsof -i :9663

# Kill the process
kill <PID>
```

### Problem: "cargo: command not found"
```bash
# Install Rust
curl --proto '=https' --tlsv1.2 -sSf https://sh.rustup.rs | sh -s -- -y
source "$HOME/.cargo/env"
```

### Problem: fishnet won't compile
```bash
cd /home/vivek-kumar/new/fishnet
git submodule update --init
```

### Problem: lila won't start
```bash
# Check the log
tail -f /path/to/lila.log

# Common issue: Redis not running
sudo systemctl start redis-server
```

## 📝 Log Files

- **lila**: Console output or `lila.log` (if using nohup)
- **lila-fishnet**: Console output or `fishnet.log` (if using nohup)  
- **fishnet client**: Console output

## 🔄 Complete Restart Sequence

```bash
# 1. Stop everything
./stop-chess-services.sh

# 2. Wait a moment
sleep 5

# 3. Start everything
./start-chess-services.sh

# 4. Check status
./show-running-services.sh
```

## 🎮 Testing Computer Play

1. ✅ Ensure all services show green checkmarks
2. 🌐 Visit: http://34.70.3.58:9663/
3. 🎯 Create a game vs Computer
4. 🎪 Try the Caesar variant!

## ⏱️ Startup Times

- **lila**: ~2-3 minutes
- **lila-fishnet**: ~30 seconds  
- **fishnet client**: ~5-10 minutes (first time compilation)

**Note**: Computer play won't work until ALL services are running! 