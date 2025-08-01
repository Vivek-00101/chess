import { h } from 'snabbdom';
import type LobbyController from '../../../ctrl';
import { option } from './option';

// Caesar variant switch modes from scalachess/core/src/main/scala/variant/CaesarVariantCompanion.scala
export const caesarSwitchModes = [
  { key: 'MoveBasedSwitch', name: 'Move-based Switch', description: 'First at move 10, then every 5 moves' },
  { key: 'TimeBasedSwitch', name: 'Time-based Switch', description: 'Every 15 seconds' },
  { key: 'PlayerInitiated', name: 'Player Initiated', description: 'Once per game per player' },
  { key: 'RandomBasedSwitch', name: 'Random Switch', description: 'Random timing' },
];

export const caesarSwitchSubTypes = [
  { key: 'DoubleSideSwitch', name: 'Double Side Switch', description: 'Switch one piece for each side (default)' },
  { key: 'SingleSideSwitch', name: 'Single Side Switch', description: 'Switch one piece for the current side only' },
];

export const caesarOptions = (ctrl: LobbyController) => {
  const { setupCtrl } = ctrl;
  
  // Only show Caesar options when Caesar variant is selected
  if (setupCtrl.variant() !== 'caesar') return null;

  return h('div.caesar-options.optional-config', [
    h('div.caesar-switch-mode', [
      h('label', { attrs: { for: 'sf_caesar_mode' } }, 'Caesar Switch Mode'),
      h(
        'select#sf_caesar_mode',
        {
          on: { 
            change: (e: Event) => {
              const mode = (e.target as HTMLSelectElement).value;
              // Store the selected Caesar mode for later submission
              setupCtrl.caesarMode = mode;
            }
          },
        },
        caesarSwitchModes.map(mode => option(mode, setupCtrl.caesarMode || 'TimeBasedSwitch')),
      ),
    ]),
    h('div.caesar-switch-subtype', [
      h('label', { attrs: { for: 'sf_caesar_switch_subtype' } }, 'Caesar Switch Subcategory'),
      h(
        'select#sf_caesar_switch_subtype',
        {
          on: {
            change: (e: Event) => {
              const subType = (e.target as HTMLSelectElement).value;
              setupCtrl.caesarSwitchSubType = subType;
            }
          },
        },
        caesarSwitchSubTypes.map(subType => option(subType, setupCtrl.caesarSwitchSubType || 'DoubleSideSwitch')),
      ),
    ]),
    h('div.caesar-mode-description', [
      h('small', (() => {
        const selectedMode = setupCtrl.caesarMode || 'TimeBasedSwitch';
        const mode = caesarSwitchModes.find(m => m.key === selectedMode);
        return mode ? mode.description : '';
      })()),
    ]),
    h('div.caesar-subtype-description', [
      h('small', (() => {
        const selectedSubType = setupCtrl.caesarSwitchSubType || 'DoubleSideSwitch';
        const subType = caesarSwitchSubTypes.find(s => s.key === selectedSubType);
        return subType ? subType.description : '';
      })()),
    ]),
    h('div.caesar-info', [
      h('div.caesar-features', [
        h('h4', 'Caesar Variant Features:'),
        h('ul', [
          h('li', '🔄 Pieces change color during gameplay'),
          h('li', '🛡️ 3 tokens per player to block switches'),
          h('li', '📊 Switches only within 10% win probability'),
          h('li', '🎯 Strategic depth with color dynamics'),
        ]),
      ]),
    ]),
  ]);
}; 