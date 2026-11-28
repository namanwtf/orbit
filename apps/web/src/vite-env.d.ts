/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_PMTILES_URL?: string;
  readonly VITE_GLYPHS_URL?: string;
  readonly VITE_VALHALLA_URL?: string;
  readonly VITE_SEARCH_INDEX_URL?: string;
  readonly VITE_FEATURES_INDEX_URL?: string;
}
