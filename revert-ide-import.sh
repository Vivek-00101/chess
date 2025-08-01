#!/bin/bash

# Revert IDE Import Script
# This script reverts the IDE import that's causing slow startup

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

echo -e "${BLUE}===========================================${NC}"
echo -e "${BLUE}    Revert IDE Import Script${NC}"
echo -e "${BLUE}===========================================${NC}"
echo -e ""
echo -e "${YELLOW}This will revert the IDE import that's causing slow startup${NC}"
echo -e ""

# Function to check what Bloop directories exist
check_bloop_directories() {
    echo -e "${YELLOW}Checking current Bloop directories...${NC}"
    
    # Check root directory
    if [ -d "$BASE_DIR/.bloop" ]; then
        echo -e "${RED}✗ Found problematic .bloop in $BASE_DIR (from IDE import)${NC}"
        return 1
    else
        echo -e "${GREEN}✓ No problematic .bloop in root directory${NC}"
    fi
    
    # Check lila directory
    if [ -d "$LILA_DIR/.bloop" ]; then
        echo -e "${GREEN}✓ Correct lila/.bloop exists${NC}"
        return 0
    else
        echo -e "${RED}✗ lila/.bloop missing${NC}"
        return 1
    fi
}

# Function to clean up IDE-generated files
cleanup_ide_files() {
    echo -e "${YELLOW}Cleaning up IDE-generated files...${NC}"
    
    # Remove problematic .bloop in root
    if [ -d "$BASE_DIR/.bloop" ]; then
        echo -e "${YELLOW}Removing problematic .bloop in root...${NC}"
        rm -rf "$BASE_DIR/.bloop"
        echo -e "${GREEN}✓ Removed problematic .bloop${NC}"
    fi
    
    # Remove any IDE-specific files
    if [ -d "$BASE_DIR/.idea" ]; then
        echo -e "${YELLOW}Removing .idea directory...${NC}"
        rm -rf "$BASE_DIR/.idea"
        echo -e "${GREEN}✓ Removed .idea directory${NC}"
    fi
    
    if [ -d "$BASE_DIR/.vscode" ]; then
        echo -e "${YELLOW}Removing .vscode directory...${NC}"
        rm -rf "$BASE_DIR/.vscode"
        echo -e "${GREEN}✓ Removed .vscode directory${NC}"
    fi
    
    # Clean SBT cache
    echo -e "${YELLOW}Cleaning SBT cache...${NC}"
    cd "$LILA_DIR"
    sbt clean
    echo -e "${GREEN}✓ Cleaned SBT cache${NC}"
}

# Function to restore original Bloop configuration
restore_bloop_config() {
    echo -e "${YELLOW}Restoring original Bloop configuration...${NC}"
    
    cd "$LILA_DIR"
    
    # Regenerate Bloop config in correct location
    echo -e "${YELLOW}Regenerating Bloop config in correct location...${NC}"
    sbt bloopInstall
    echo -e "${GREEN}✓ Regenerated Bloop config${NC}"
}

# Main revert process
main() {
    echo -e "${YELLOW}Starting revert process...${NC}"
    
    # Check current state
    check_bloop_directories
    
    # Clean up IDE files
    cleanup_ide_files
    
    # Restore original configuration
    restore_bloop_config
    
    # Verify fix
    echo -e "${YELLOW}Verifying fix...${NC}"
    if check_bloop_directories; then
        echo -e "${GREEN}✓ Revert completed successfully!${NC}"
        echo -e "${BLUE}Your server should now start fast again.${NC}"
    else
        echo -e "${RED}✗ Revert failed${NC}"
        exit 1
    fi
}

# Handle command line arguments
case "${1:-}" in
    "check")
        check_bloop_directories
        ;;
    "clean")
        cleanup_ide_files
        ;;
    "restore")
        restore_bloop_config
        ;;
    *)
        main
        ;;
esac 