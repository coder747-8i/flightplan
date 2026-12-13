// Writes the web app's chart style (web/src/lib/chart/style.ts) as MapLibre style JSON for the
// Android app, day and night, so both apps draw the same chart. The server's address is left
// as FP_SERVER_ORIGIN; the app puts the real one in at runtime.
//   ~/.local/node/bin/node android/tools/export-style.mjs
import { build } from '../../web/node_modules/esbuild/lib/main.js'
import { mkdirSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { tmpdir } from 'node:os'

const here = dirname(fileURLToPath(import.meta.url))
const web = join(here, '../../web/src/lib/chart')
const out = join(here, '../app/src/main/assets')
const tmp = join(tmpdir(), `fp-style-${process.pid}.mjs`)

await build({
  stdin: {
    contents: `export { buildStyle as buildBase, LAYER_GROUPS, AIRSPACE_FILTERS } from './style.ts'\nexport { DAY, NIGHT } from './palette.ts'\n`,
    resolveDir: web, loader: 'ts',
  },
  bundle: true, format: 'esm', platform: 'neutral', outfile: tmp, logLevel: 'error',
  external: ['maplibre-gl'],
  banner: { js: "globalThis.location = { origin: 'FP_SERVER_ORIGIN' };" },
})
const mod = await import(pathToFileURL(tmp).href)
const m = { ...mod }
// The web sets each airspace layer's filter after the style loads (MapView.svelte); put the same
// filters in the style itself, or every airspace layer draws every kind of airspace.
m.buildStyle = (pal) => {
  const s = m.buildBase(pal)
  for (const l of s.layers) if (m.AIRSPACE_FILTERS[l.id]) l.filter = m.AIRSPACE_FILTERS[l.id]
  return s
}

// The Garmin-style base map (owner's request): no OpenStreetMap at all. Terrain tinted by
// elevation in Garmin's greens, tans and browns, stronger relief, oceans from the elevation
// data (below sea level), and the FAA layers on top unchanged.
const GARMIN_DAY = [
  [-1, '#a6c8e4'], [0, '#86ad72'], [150, '#98b97c'], [300, '#adc485'], [600, '#c7cc90'],
  [900, '#d6c995'], [1200, '#d3b986'], [1500, '#c5a276'], [1900, '#b38c66'], [2400, '#a17c5f'],
  [3000, '#9b8d84'], [3600, '#c9c4bf'], [4200, '#f4f4f4'],
]
const GARMIN_NIGHT = [
  [-1, '#16283a'], [0, '#1d2a1c'], [300, '#232f20'], [900, '#2f2e22'], [1500, '#33291f'],
  [2400, '#2e251f'], [3600, '#3a3836'], [4200, '#4a4a4a'],
]
function garmin(style, night) {
  const relief = night ? GARMIN_NIGHT : GARMIN_DAY
  const layers = style.layers
    .filter((l) => l.source !== 'base')
    .map((l) => {
      if (l.type === 'color-relief') {
        return { ...l, paint: { ...l.paint, 'color-relief-color': ['interpolate', ['linear'], ['elevation'], ...relief.flat()] } }
      }
      if (l.type === 'hillshade') {
        return { ...l, paint: { ...l.paint, 'hillshade-exaggeration': night ? 0.55 : 0.5, 'hillshade-shadow-color': night ? '#000000' : '#3b3226' } }
      }
      return l
    })
  const { base, ...sources } = style.sources
  return { ...style, sources, layers }
}

mkdirSync(out, { recursive: true })
writeFileSync(join(out, 'style-day.json'), JSON.stringify(m.buildStyle(m.DAY)))
writeFileSync(join(out, 'style-night.json'), JSON.stringify(m.buildStyle(m.NIGHT)))
writeFileSync(join(out, 'garmin-day.json'), JSON.stringify(garmin(m.buildStyle(m.DAY), false)))
writeFileSync(join(out, 'garmin-night.json'), JSON.stringify(garmin(m.buildStyle(m.NIGHT), true)))
writeFileSync(join(out, 'layer-groups.json'), JSON.stringify(m.LAYER_GROUPS))
writeFileSync(join(out, 'palette.json'), JSON.stringify({ day: m.DAY, night: m.NIGHT }))
console.log('wrote', out)
