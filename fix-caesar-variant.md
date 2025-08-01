# Caesar Variant Fix

## Why Caesar Variant May Not Show Up

The Caesar variant is implemented in the backend (scalachess and lila) but may not be visible in the frontend for these reasons:

### 1. **Frontend Configuration**
The variant needs to be properly configured in the UI components:

- `lila/ui/lobby/src/options.ts` - Variant list for lobby
- `lila/ui/common/src/variant.ts` - Variant configurations  
- `lila/modules/setup/src/main/ui/SetupUi.scala` - Setup form variants

### 2. **Missing Translation Keys**
Caesar variant needs translation keys in the i18n files.

### 3. **Rating System Integration**
The variant needs proper integration in the rating system:
- `lila/modules/rating/src/main/UserPerfs.scala`
- `lila/modules/rating/src/main/PerfType.scala`

## Current Status

✅ **Backend Implementation**: Complete in scalachess
✅ **Lila Integration**: Mostly complete
✅ **Rating System**: Configured
⚠️ **Frontend Display**: May need verification
⚠️ **Translation**: May need updates

## How to Enable Caesar Variant

1. **Check if it's already available:**
   - Go to http://34.70.3.58:9663
   - Try creating a custom game
   - Look for "Caesar" in the variant dropdown

2. **If not visible, the issue might be:**
   - Frontend compilation (run `./lila.sh assets` to rebuild)
   - Browser cache (clear cache and refresh)
   - Translation files missing

3. **To force enable it:**
   - Ensure all services are running
   - Clear browser cache
   - Check browser console for JavaScript errors

## Caesar Variant Features

When working, the Caesar variant includes:
- **Piece Color Switching**: Pieces change color during gameplay
- **Strategic Tokens**: Players can use tokens to block switches
- **Multiple Switch Modes**: Move-based, time-based, player-initiated, or random
- **Win Probability Checks**: Switches only occur within 10% win probability threshold

The variant is fully implemented and should work once properly connected to the frontend. 