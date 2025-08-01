# Lila Development Mode Guide

## 🚀 Quick Start

### Start Development Server
```bash
./dev-start.sh
```

### Stop Development Server
```bash
./dev-start.sh stop
```

### Check Server Status
```bash
./dev-start.sh status
```

## 🔥 Hot Reloading Features

### What Happens When You Make Changes:

1. **Scala/Java Files**: Auto-recompiles and restarts
2. **Configuration Files**: Auto-reloads
3. **Template Files**: Auto-refreshes
4. **Static Assets**: Auto-serves

### File Types That Auto-Reload:
- ✅ `.scala` files
- ✅ `.java` files  
- ✅ `.conf` files
- ✅ `.html` templates
- ✅ `.css` files
- ✅ `.js` files
- ✅ `.json` files

### File Types That Require Manual Restart:
- ❌ `build.sbt` (project configuration)
- ❌ `plugins.sbt` (SBT plugins)
- ❌ Database schema changes

## 📁 Development Workflow

### 1. Start Development Server
```bash
./dev-start.sh
```

### 2. Make Changes to Code
Edit any `.scala`, `.java`, or configuration files

### 3. Watch Auto-Reload
The server will automatically:
- Detect changes
- Recompile affected files
- Restart the application
- Show compilation status

### 4. Test Changes
Visit `http://localhost:9663` to see your changes

## ⚡ Performance Tips

### Fast Startup (After First Run)
```bash
./dev-start.sh
```
- First run: 2-3 minutes
- Subsequent runs: 30-60 seconds

### Clean Start (If Issues)
```bash
./dev-start.sh clean
```
- Cleans all compiled files
- Fresh compilation
- Use when you have compilation errors

### Pre-compile Only
```bash
./dev-start.sh compile
```
- Compiles without starting server
- Useful for checking syntax errors

## 🔧 Development Commands

### Inside SBT Console
When the server is running, you can use these commands:

```scala
// Reload configuration
reload

// Compile current changes
compile

// Run tests
test

// Clean project
clean

// Exit SBT
exit
```

### Useful SBT Commands
```bash
# Start with specific JVM options
sbt -J-Xms2g -J-Xmx4g ~run

# Start with debug logging
sbt -Dlogger.level=DEBUG ~run

# Start with specific configuration
sbt -Dconfig.file=conf/application.dev.conf ~run
```

## 🐛 Troubleshooting

### Server Won't Start
```bash
# Check if port is in use
lsof -i :9663

# Kill existing process
pkill -f "sbt.*run"

# Clean and restart
./dev-start.sh clean
```

### Changes Not Reloading
1. Check file permissions
2. Ensure file is in correct directory
3. Try manual reload: `reload` in SBT console

### Memory Issues
```bash
# Increase JVM memory
sbt -J-Xms4g -J-Xmx8g ~run
```

## 📊 Monitoring

### View Real-time Logs
The development server shows:
- Compilation status
- Hot reload events
- Application logs
- Error messages

### Log Files
- Application logs: `lila/lila.log`
- SBT logs: Console output
- Error logs: Console output

## 🎯 Best Practices

1. **Keep Server Running**: Don't stop/start frequently
2. **Use Hot Reload**: Let SBT handle recompilation
3. **Monitor Console**: Watch for compilation errors
4. **Test Incrementally**: Make small changes and test
5. **Use Clean When Needed**: Only when you have issues

## 🔄 Development vs Production

### Development Mode (`~run`)
- ✅ Hot reloading
- ✅ Fast iteration
- ✅ Debug logging
- ✅ Development optimizations

### Production Mode (`run`)
- ❌ No hot reloading
- ❌ Slower startup
- ✅ Production optimizations
- ✅ Full compilation 