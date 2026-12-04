/** Short driver-facing verbs for a maneuver ("Turn right", "Keep left", "Exit 3"). */
import type { NavStep } from './route';

const side = (m?: string) => (m?.includes('left') ? 'left' : m?.includes('right') ? 'right' : '');

export function maneuverVerb(step: NavStep): string {
  const m = step.modifier;
  switch (step.type) {
    case 'arrive':
      return 'Arrive';
    case 'depart':
      return 'Head out';
    case 'rotary':
    case 'roundabout':
      return step.exit ? `Roundabout, exit ${step.exit}` : 'Enter the roundabout';
    case 'exit rotary':
    case 'exit roundabout':
      return 'Exit the roundabout';
    case 'off ramp':
      return side(m) ? `Exit ${side(m)}` : 'Take the exit';
    case 'on ramp':
      return side(m) ? `Ramp ${side(m)}` : 'Take the ramp';
    case 'fork':
      return side(m) ? `Keep ${side(m)}` : 'Keep straight';
    case 'merge':
      return side(m) ? `Merge ${side(m)}` : 'Merge';
    case 'end of road':
      return side(m) ? `At the end, turn ${side(m)}` : 'At the end of the road';
    case 'continue':
    case 'new name':
      // A continue/new-name step can still carry a real turn: label the modifier, never a flat "Continue".
      if (m === 'uturn') return 'Make a U-turn';
      if (m?.startsWith('slight')) return `Keep ${side(m)}`;
      if (m?.startsWith('sharp')) return `Sharp ${side(m)}`;
      return side(m) ? `Turn ${side(m)}` : 'Continue';
  }
  if (m === 'uturn') return 'Make a U-turn';
  if (m === 'straight') return 'Go straight';
  if (m?.startsWith('slight')) return `Bear ${side(m)}`;
  if (m?.startsWith('sharp')) return `Sharp ${side(m)}`;
  return side(m) ? `Turn ${side(m)}` : 'Continue';
}

/** "onto X" / "towards X" tail for the second line. */
export function maneuverTarget(step: NavStep, destination: string): string {
  if (step.type === 'arrive') return destination;
  const where = step.banner || step.name || step.ref;
  if (!where) return '';
  return step.type === 'off ramp' || step.type === 'fork' ? `towards ${where}` : `onto ${where}`;
}
