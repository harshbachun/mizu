/**
 * Scene palettes for the system appearance. Dark is the blue hour before a
 * tofu run; light is the same road just after sunrise. The car's dash and the
 * cup stay the same, only the world outside and the trim change.
 */
export interface Theme {
  name: 'night' | 'day'
  sky: [number, string][]
  stars: number
  mountainFar: string
  mountainNear: string
  ground: [string, string]
  road: string
  glow: string
  edge: string // rgb triplet, alpha applied per row
  dash: string // rgb triplet
  rail: string // rgb triplet
  roof: string
  pillar: string
  dashLip: string
}

export const NIGHT: Theme = {
  name: 'night',
  sky: [[0, '#0d1222'], [0.45, '#1f2b4a'], [0.78, '#52668f'], [0.93, '#b49a95'], [1, '#e2b48d']],
  stars: 1,
  mountainFar: '#34415f',
  mountainNear: '#1d2639',
  ground: ['#141a29', '#0c1019'],
  road: '#252b3b',
  glow: 'rgba(255, 214, 160, 0.22)',
  edge: '222, 228, 240',
  dash: '240, 200, 120',
  rail: '170, 180, 200',
  roof: '#07090f',
  pillar: '#080b12',
  dashLip: 'rgba(160, 180, 220, 0.22)',
}

export const DAY: Theme = {
  name: 'day',
  sky: [[0, '#5d8fcf'], [0.5, '#93bbe6'], [0.82, '#cfe0f0'], [0.95, '#f2e6d6'], [1, '#f7e2c4']],
  stars: 0,
  mountainFar: '#9db2cc',
  mountainNear: '#6e8a74',
  ground: ['#55705a', '#34463a'],
  road: '#5f6571',
  glow: 'rgba(255, 240, 210, 0)',
  edge: '245, 247, 250',
  dash: '246, 196, 84',
  rail: '215, 222, 230',
  roof: '#cfccc4',
  pillar: '#c3bfb6',
  dashLip: 'rgba(220, 235, 255, 0.35)',
}

const query = window.matchMedia('(prefers-color-scheme: light)')
let current: Theme = query.matches ? DAY : NIGHT
const listeners: ((t: Theme) => void)[] = []
query.addEventListener('change', () => {
  current = query.matches ? DAY : NIGHT
  listeners.forEach((fn) => fn(current))
})

export const theme = () => current
export function onTheme(fn: (t: Theme) => void) {
  listeners.push(fn)
  fn(current)
}

/** The palettes as shipped, before the preview's design panel changed anything. */
export const DEFAULT_THEMES: Record<Theme['name'], Theme> = {
  night: structuredClone(NIGHT),
  day: structuredClone(DAY),
}

/** Reset palette `name` to its defaults, then lay `fields` over it (the design panel). */
export function setThemeFields(name: Theme['name'], fields: Partial<Theme>) {
  const t = name === 'night' ? NIGHT : DAY
  Object.assign(t, structuredClone(DEFAULT_THEMES[name]), structuredClone(fields))
}
