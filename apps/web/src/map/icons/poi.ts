/**
 * Orbit's points of interest: which OpenMapTiles "poi" features the map draws,
 * with which icon, in which category colour and from which zoom.
 *
 * One table drives both the map style (style.ts builds its icon and filter
 * expressions from it) and the sprite sheet (scripts/export-sprites.mjs draws
 * one badge per icon from the glyphs in this folder), so the two cannot drift.
 *
 * Glyphs are Orbit's own SVG drawings (icons/<glyph>.svg, 24 px grid, one
 * colour: currentColor). Each icon is a glyph on a rounded badge in its
 * category colour; the same glyph may appear in several categories (a bicycle
 * is a rental in transport, a rack in parking, a shop in shopping).
 *
 * Matching: a feature's `subclass` is looked up first, then its `class`
 * (the OpenMapTiles values Planetiler writes). Anything not listed is not
 * drawn: gates, bollards, waste baskets, private gardens, offices and the like
 * are about half of a dense city's POIs and only clutter a navigation map.
 */
export type PoiCategory =
  | 'food'
  | 'shopping'
  | 'transport'
  | 'health'
  | 'education'
  | 'leisure'
  | 'lodging'
  | 'fuel'
  | 'parking'
  | 'tourism'
  | 'services'
  | 'worship';

export const POI_CATEGORIES: readonly PoiCategory[] = [
  'food',
  'shopping',
  'transport',
  'health',
  'education',
  'leisure',
  'lodging',
  'fuel',
  'parking',
  'tourism',
  'services',
  'worship',
];

/** Zoom tiers: a POI appears from its tier's zoom on. */
export type PoiTier = 13 | 14 | 15 | 16 | 17;
export const POI_TIERS: readonly PoiTier[] = [13, 14, 15, 16, 17];

export interface PoiRule {
  /** Sprite image id (without the "poi-" prefix) — unique. */
  icon: string;
  /** SVG file in this folder (without ".svg"). */
  glyph: string;
  category: PoiCategory;
  /** OpenMapTiles `class` values (matched after subclasses). */
  classes?: string[];
  /** OpenMapTiles `subclass` values (matched first). */
  subclasses?: string[];
  minzoom: PoiTier;
}

/**
 * The catalogue. Order matters only for readability; an OpenMapTiles value
 * may appear in one rule only (checked by the tests).
 */
export const POI_RULES: readonly PoiRule[] = [
  // Food & drink
  { icon: 'restaurant', glyph: 'restaurant', category: 'food', classes: ['restaurant'], minzoom: 16 },
  { icon: 'cafe', glyph: 'cafe', category: 'food', classes: ['cafe'], minzoom: 16 },
  { icon: 'fast-food', glyph: 'fast-food', category: 'food', classes: ['fast_food'], minzoom: 16 },
  { icon: 'bar', glyph: 'bar', category: 'food', classes: ['bar'], minzoom: 16 },
  { icon: 'pub', glyph: 'pub', category: 'food', classes: ['beer'], minzoom: 16 },
  { icon: 'ice-cream', glyph: 'ice-cream', category: 'food', classes: ['ice_cream'], minzoom: 16 },
  { icon: 'bakery', glyph: 'bakery', category: 'food', classes: ['bakery'], minzoom: 16 },

  // Shopping
  { icon: 'mall', glyph: 'shop', category: 'shopping', subclasses: ['mall', 'department_store'], minzoom: 15 },
  { icon: 'supermarket', glyph: 'grocery', category: 'shopping', subclasses: ['supermarket'], minzoom: 15 },
  {
    icon: 'grocery',
    glyph: 'grocery',
    category: 'shopping',
    classes: ['grocery', 'butcher'],
    subclasses: ['convenience', 'general'],
    minzoom: 16,
  },
  { icon: 'clothes', glyph: 'clothes', category: 'shopping', classes: ['clothing_store'], subclasses: ['shoes'], minzoom: 16 },
  { icon: 'books', glyph: 'book', category: 'shopping', subclasses: ['books'], minzoom: 16 },
  { icon: 'bicycle-shop', glyph: 'bicycle', category: 'shopping', classes: ['bicycle'], minzoom: 16 },
  { icon: 'shop', glyph: 'shop', category: 'shopping', classes: ['shop', 'alcohol_shop', 'music'], minzoom: 16 },

  // Transport
  { icon: 'rail', glyph: 'rail', category: 'transport', subclasses: ['station', 'halt'], minzoom: 13 },
  { icon: 'metro', glyph: 'metro', category: 'transport', subclasses: ['subway'], minzoom: 13 },
  { icon: 'ferry', glyph: 'ferry', category: 'transport', classes: ['ferry_terminal'], minzoom: 13 },
  { icon: 'bus-station', glyph: 'bus', category: 'transport', subclasses: ['bus_station'], minzoom: 14 },
  { icon: 'tram', glyph: 'tram', category: 'transport', subclasses: ['tram_stop'], minzoom: 15 },
  { icon: 'bus', glyph: 'bus', category: 'transport', subclasses: ['bus_stop'], minzoom: 16 },
  { icon: 'bicycle-rental', glyph: 'bicycle', category: 'transport', classes: ['bicycle_rental'], minzoom: 16 },
  { icon: 'metro-entrance', glyph: 'metro', category: 'transport', subclasses: ['subway_entrance', 'train_station_entrance'], minzoom: 17 },

  // Health
  { icon: 'hospital', glyph: 'hospital', category: 'health', subclasses: ['hospital'], minzoom: 14 },
  { icon: 'pharmacy', glyph: 'pharmacy', category: 'health', classes: ['pharmacy'], minzoom: 15 },
  { icon: 'doctor', glyph: 'doctor', category: 'health', classes: ['doctors', 'hospital'], minzoom: 16 },
  { icon: 'dentist', glyph: 'dentist', category: 'health', classes: ['dentist'], minzoom: 16 },
  { icon: 'vet', glyph: 'paw', category: 'health', classes: ['veterinary'], minzoom: 17 },

  // Education
  { icon: 'college', glyph: 'college', category: 'education', classes: ['college'], minzoom: 14 },
  { icon: 'library', glyph: 'book', category: 'education', subclasses: ['library'], minzoom: 15 },
  { icon: 'kindergarten', glyph: 'school', category: 'education', subclasses: ['kindergarten'], minzoom: 16 },
  { icon: 'school', glyph: 'school', category: 'education', classes: ['school'], minzoom: 15 },

  // Leisure & parks
  { icon: 'stadium', glyph: 'sports', category: 'leisure', classes: ['stadium'], minzoom: 14 },
  { icon: 'zoo', glyph: 'paw', category: 'leisure', subclasses: ['zoo'], minzoom: 14 },
  { icon: 'park', glyph: 'park', category: 'leisure', subclasses: ['park'], minzoom: 15 },
  { icon: 'golf', glyph: 'golf', category: 'leisure', classes: ['golf'], minzoom: 15 },
  { icon: 'cinema', glyph: 'cinema', category: 'leisure', classes: ['cinema'], minzoom: 15 },
  { icon: 'theatre', glyph: 'theatre', category: 'leisure', classes: ['theatre'], minzoom: 15 },
  { icon: 'swimming', glyph: 'swimming', category: 'leisure', classes: ['swimming_pool', 'swimming', 'water_park'], minzoom: 16 },
  { icon: 'sports', glyph: 'sports', category: 'leisure', classes: ['sports_centre', 'ice_rink'], minzoom: 16 },
  { icon: 'playground', glyph: 'playground', category: 'leisure', classes: ['playground'], minzoom: 16 },
  { icon: 'petting-zoo', glyph: 'paw', category: 'leisure', classes: ['zoo'], minzoom: 16 },
  { icon: 'garden', glyph: 'park', category: 'leisure', classes: ['dog_park', 'picnic_site', 'park'], minzoom: 17 },
  { icon: 'pitch', glyph: 'sports', category: 'leisure', classes: ['pitch'], minzoom: 17 },

  // Lodging
  { icon: 'hotel', glyph: 'bed', category: 'lodging', classes: ['lodging'], minzoom: 15 },
  { icon: 'campsite', glyph: 'tent', category: 'lodging', classes: ['campsite'], minzoom: 15 },

  // Fuel & EV charging (kept while driving)
  { icon: 'fuel', glyph: 'fuel', category: 'fuel', subclasses: ['fuel'], minzoom: 14 },
  { icon: 'charging', glyph: 'charging', category: 'fuel', subclasses: ['charging_station'], minzoom: 16 },

  // Parking (car parking kept while driving)
  { icon: 'parking', glyph: 'parking', category: 'parking', classes: ['parking', 'motorcycle_parking'], minzoom: 16 },
  { icon: 'bicycle-parking', glyph: 'bicycle', category: 'parking', classes: ['bicycle_parking'], minzoom: 17 },

  // Tourism
  { icon: 'museum', glyph: 'museum', category: 'tourism', classes: ['museum'], minzoom: 14 },
  { icon: 'castle', glyph: 'castle', category: 'tourism', classes: ['castle'], minzoom: 14 },
  { icon: 'theme-park', glyph: 'star', category: 'tourism', classes: ['theme_park'], minzoom: 14 },
  { icon: 'attraction', glyph: 'star', category: 'tourism', subclasses: ['attraction'], minzoom: 15 },
  { icon: 'monument', glyph: 'monument', category: 'tourism', classes: ['monument'], minzoom: 15 },
  { icon: 'gallery', glyph: 'gallery', category: 'tourism', subclasses: ['gallery', 'arts_centre'], minzoom: 15 },
  { icon: 'information', glyph: 'information', category: 'tourism', subclasses: ['visitor_centre', 'office'], minzoom: 16 },
  { icon: 'viewpoint', glyph: 'viewpoint', category: 'tourism', subclasses: ['viewpoint'], minzoom: 16 },
  { icon: 'artwork', glyph: 'gallery', category: 'tourism', classes: ['art_gallery'], minzoom: 17 },

  // Services
  { icon: 'town-hall', glyph: 'town-hall', category: 'services', subclasses: ['townhall'], minzoom: 14 },
  { icon: 'police', glyph: 'police', category: 'services', classes: ['police'], minzoom: 15 },
  { icon: 'post-office', glyph: 'post', category: 'services', subclasses: ['post_office'], minzoom: 15 },
  { icon: 'courthouse', glyph: 'town-hall', category: 'services', subclasses: ['courthouse'], minzoom: 15 },
  { icon: 'public-building', glyph: 'town-hall', category: 'services', classes: ['town_hall'], minzoom: 16 },
  { icon: 'fire-station', glyph: 'fire', category: 'services', classes: ['fire_station'], minzoom: 16 },
  { icon: 'bank', glyph: 'bank', category: 'services', classes: ['bank'], minzoom: 16 },
  { icon: 'atm', glyph: 'atm', category: 'services', classes: ['atm'], minzoom: 16 },
  { icon: 'car', glyph: 'car', category: 'services', classes: ['car'], minzoom: 16 },
  { icon: 'toilets', glyph: 'toilets', category: 'services', classes: ['toilets'], minzoom: 17 },
  { icon: 'drinking-water', glyph: 'water', category: 'services', classes: ['drinking_water'], minzoom: 17 },
  { icon: 'laundry', glyph: 'laundry', category: 'services', classes: ['laundry'], minzoom: 17 },
  { icon: 'hairdresser', glyph: 'scissors', category: 'services', classes: ['hairdresser'], minzoom: 17 },
  { icon: 'post-box', glyph: 'post', category: 'services', subclasses: ['post_box'], minzoom: 17 },

  // Worship: one glyph for every faith (no religious symbol is singled out).
  { icon: 'worship', glyph: 'worship', category: 'worship', classes: ['place_of_worship'], minzoom: 15 },
];

/**
 * The points of interest kept on the map while navigating by car: a curated,
 * zoom-tiered set of landmarks a driver steers by, plus the places a driver
 * stops at. Everything else is hidden (setNavigationPois) so the follow map
 * stays calm. The set is tiered for free by each rule's own `minzoom`, so it
 * thins out with distance: the few most prominent landmarks (transit hubs)
 * show from the low tiers, and more of them appear as the camera zooms in.
 *
 *  - stops a driver makes:        fuel, EV charging, car parking
 *  - transit a driver steers by:  rail / metro / ferry / bus / tram stations
 *  - prominent civic landmarks:   hospitals, places of worship, schools, colleges
 *  - large destinations:          malls, supermarkets, parks
 *
 * Listed by icon id (each icon belongs to exactly one rule) so the set is
 * explicit and can cross categories; the test pins the whole list and the
 * zoom tier each entry draws from.
 */
export const DRIVE_ICONS: readonly string[] = [
  // The driver's own stops.
  'fuel',
  'charging',
  'parking',
  // Transit hubs — the lowest tiers, so they show earliest and from far out.
  'rail',
  'metro',
  'ferry',
  'bus-station',
  'tram',
  // Civic landmarks people navigate by.
  'hospital',
  'worship',
  'college',
  'school',
  // Large destinations.
  'mall',
  'supermarket',
  'park',
];

export const isDriveRule = (r: PoiRule): boolean => DRIVE_ICONS.includes(r.icon);

export const POI_IMAGE_PREFIX = 'poi-';
export const poiImageId = (icon: string): string => `${POI_IMAGE_PREFIX}${icon}`;

export interface PoiColours {
  /** Badge fill. */
  badge: string;
  /** Label text (readable on the land colour). */
  label: string;
}

export interface PoiTheme {
  /** Glyph colour on the badge. */
  glyph: string;
  /** Thin ring around the badge that separates it from roads and buildings. */
  ring: string;
  categories: Record<PoiCategory, PoiColours>;
}

/**
 * Category colours per theme. One hue per category, spread around the wheel;
 * night badges are darker and less saturated so they do not glare, night
 * labels lighter so they read on the dark land.
 */
export const POI_THEMES: Record<'night' | 'day', PoiTheme> = {
  day: {
    glyph: '#ffffff',
    ring: '#ffffff',
    categories: {
      food: { badge: '#e8682c', label: '#b04c1a' },
      shopping: { badge: '#8a5ad8', label: '#6a42b4' },
      transport: { badge: '#4a5fd0', label: '#3345a6' },
      health: { badge: '#d9404e', label: '#ad2a37' },
      education: { badge: '#9a7442', label: '#77582e' },
      leisure: { badge: '#2e9a5a', label: '#217544' },
      lodging: { badge: '#c8458a', label: '#a1336d' },
      fuel: { badge: '#10877f', label: '#0b6a64' },
      parking: { badge: '#2f7ee0', label: '#2361b5' },
      tourism: { badge: '#c0871a', label: '#8f630e' },
      services: { badge: '#687588', label: '#4b5667' },
      worship: { badge: '#7a8040', label: '#5c612f' },
    },
  },
  night: {
    glyph: '#f1f4f8',
    ring: '#0d121c',
    categories: {
      food: { badge: '#c45a28', label: '#f0a072' },
      shopping: { badge: '#7652b8', label: '#bba0ee' },
      transport: { badge: '#4253b0', label: '#a4b0f0' },
      health: { badge: '#b93a46', label: '#f19aa2' },
      education: { badge: '#86663c', label: '#d6b88c' },
      leisure: { badge: '#2a8250', label: '#86d4a4' },
      lodging: { badge: '#a83e77', label: '#eea2c8' },
      fuel: { badge: '#0f746d', label: '#7fd3cb' },
      parking: { badge: '#2a6cc0', label: '#9cc4f5' },
      tourism: { badge: '#a6761b', label: '#e8c37a' },
      services: { badge: '#5a6577', label: '#b3bdcc' },
      worship: { badge: '#6a6f3a', label: '#c6ca92' },
    },
  },
};

/** Road reference shields (generic for now; country sign styles come later). */
export interface ShieldColours {
  fill: string;
  border: string;
  text: string;
}
export const SHIELD_THEMES: Record<'night' | 'day', { plain: ShieldColours; strong: ShieldColours }> = {
  day: {
    plain: { fill: '#ffffff', border: '#9aa3b5', text: '#374151' },
    strong: { fill: '#3f4a63', border: '#2a3246', text: '#ffffff' },
  },
  night: {
    plain: { fill: '#273145', border: '#3b4760', text: '#c4cddc' },
    strong: { fill: '#3d4c70', border: '#536488', text: '#eef2f8' },
  },
};

/** Sprite geometry (CSS px at @1x), shared by the exporter and the style. */
export const SPRITE = {
  /** Badge image size, ring included. */
  badge: 22,
  /** Ring width. */
  ring: 2,
  /** Corner radius of the badge (inside the ring). */
  radius: 5.5,
  /** Glyph scale: 24-unit grid → px. */
  glyphScale: 0.6,
  /** Shield image: width, height, corner radius. */
  shield: { width: 24, height: 18, radius: 4 },
} as const;

export const SHIELD_IMAGES = { plain: 'shield', strong: 'shield-strong' } as const;

/** Every OpenMapTiles value → its rule, subclasses and classes separately. */
export function poiLookup(rules: readonly PoiRule[] = POI_RULES): {
  bySubclass: Map<string, PoiRule>;
  byClass: Map<string, PoiRule>;
} {
  const bySubclass = new Map<string, PoiRule>();
  const byClass = new Map<string, PoiRule>();
  for (const r of rules) {
    for (const s of r.subclasses ?? []) bySubclass.set(s, r);
    for (const c of r.classes ?? []) byClass.set(c, r);
  }
  return { bySubclass, byClass };
}

/** The rule a feature falls under (same logic as the style's expressions). */
export function poiRuleFor(props: { class?: unknown; subclass?: unknown }, rules: readonly PoiRule[] = POI_RULES): PoiRule | undefined {
  const { bySubclass, byClass } = poiLookup(rules);
  return bySubclass.get(String(props.subclass ?? '')) ?? byClass.get(String(props.class ?? ''));
}
