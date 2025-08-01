#!/bin/bash

# Git Setup Script for Lila Chess Project
# This script sets up Git with proper configuration and initial commit

set -e

# Colors for output
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
BLUE='\033[0;34m'
NC='\033[0m' # No Color

echo -e "${BLUE}===========================================${NC}"
echo -e "${BLUE}    Git Setup for Lila Chess Project${NC}"
echo -e "${BLUE}===========================================${NC}"
echo -e ""

# Function to check if Git is installed
check_git() {
    if ! command -v git &> /dev/null; then
        echo -e "${RED}Error: Git is not installed${NC}"
        echo -e "${YELLOW}Please install Git first:${NC}"
        echo -e "${YELLOW}  sudo apt-get install git${NC}"
        exit 1
    fi
    echo -e "${GREEN}✓ Git is installed${NC}"
}

# Function to configure Git
configure_git() {
    echo -e "${YELLOW}Configuring Git...${NC}"
    
    # Set your Git configuration (you can modify these)
    git config --global user.name "Vivek Kumar"
    git config --global user.email "00101vivekkumar@gmail.com"
    
    # Set default branch to main
    git config --global init.defaultBranch main
    
    # Set line ending configuration
    git config --global core.autocrlf input
    git config --global core.eol lf
    
    echo -e "${GREEN}✓ Git configured${NC}"
}

# Function to initialize Git repository
init_git() {
    echo -e "${YELLOW}Initializing Git repository...${NC}"
    
    # Initialize Git
    git init
    
    # Add .gitignore
    if [ -f ".gitignore" ]; then
        git add .gitignore
        echo -e "${GREEN}✓ Added .gitignore${NC}"
    else
        echo -e "${RED}Error: .gitignore not found${NC}"
        exit 1
    fi
    
    echo -e "${GREEN}✓ Git repository initialized${NC}"
}

# Function to add files to Git
add_files() {
    echo -e "${YELLOW}Adding files to Git...${NC}"
    
    # Add all files (respecting .gitignore)
    git add .
    
    # Show what will be committed
    echo -e "${BLUE}Files to be committed:${NC}"
    git status --porcelain
    
    echo -e "${GREEN}✓ Files added to Git${NC}"
}

# Function to make initial commit
make_commit() {
    echo -e "${YELLOW}Making initial commit...${NC}"
    
    # Check if there are files to commit
    if git diff --cached --quiet; then
        echo -e "${YELLOW}No files to commit${NC}"
        return 0
    fi
    
    # Make initial commit
    git commit -m "Initial commit: Lila chess server setup

- Added Lila chess server project
- Added comprehensive .gitignore
- Added startup scripts and configuration
- Added development tools and scripts

Project structure:
- lila/ - Main chess server
- lila-ws/ - WebSocket service  
- lila-fishnet/ - Fishnet proxy
- fishnet/ - Fishnet client
- logs/ - Application logs
- Scripts for development and deployment"
    
    echo -e "${GREEN}✓ Initial commit created${NC}"
}

# Function to show Git status
show_status() {
    echo -e "${BLUE}===========================================${NC}"
    echo -e "${BLUE}    Git Status${NC}"
    echo -e "${BLUE}===========================================${NC}"
    
    echo -e "${YELLOW}Repository status:${NC}"
    git status
    
    echo -e "${YELLOW}Recent commits:${NC}"
    git log --oneline -5
    
    echo -e "${YELLOW}Branch information:${NC}"
    git branch -v
}

# Function to create remote repository instructions
create_remote_instructions() {
    echo -e "${BLUE}===========================================${NC}"
    echo -e "${BLUE}    Next Steps for Remote Repository${NC}"
    echo -e "${BLUE}===========================================${NC}"
    echo -e ""
    echo -e "${YELLOW}To connect to a remote repository:${NC}"
    echo -e ""
    echo -e "1. Create a new repository on GitHub/GitLab:"
    echo -e "   - Go to github.com or gitlab.com"
    echo -e "   - Create a new repository"
    echo -e "   - Don't initialize with README (we already have files)"
    echo -e ""
    echo -e "2. Connect your local repository:"
    echo -e "   git remote add origin https://github.com/Vivek-00101/chess.git"
    echo -e ""
    echo -e "3. Push your code:"
    echo -e "   git push -u origin main"
    echo -e ""
    echo -e "${GREEN}Your Git repository is ready!${NC}"
}

# Main function
main() {
    echo -e "${YELLOW}Starting Git setup...${NC}"
    
    # Check Git installation
    check_git
    
    # Configure Git
    configure_git
    
    # Initialize Git
    init_git
    
    # Add files
    add_files
    
    # Make initial commit
    make_commit
    
    # Show status
    show_status
    
    # Show remote instructions
    create_remote_instructions
}

# Handle command line arguments
case "${1:-}" in
    "check")
        check_git
        ;;
    "config")
        configure_git
        ;;
    "init")
        init_git
        ;;
    "add")
        add_files
        ;;
    "commit")
        make_commit
        ;;
    "status")
        show_status
        ;;
    *)
        main
        ;;
esac 