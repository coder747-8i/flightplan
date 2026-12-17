<script lang="ts">
  // The owner's waypoints and landing strips (stores/points.svelte.ts): strips drawn to scale,
  // a marker and a name for each, click one to edit it, and "click the map to place" mode.
  import type { GeoJSONSource, Map as MLMap, MapMouseEvent } from 'maplibre-gl'
  import { onMount } from 'svelte'
  import { mapRef } from './mapRef'
  import { app } from '../stores/app.svelte'
  import { points } from '../stores/points.svelte'
  import { allRunways, designator, runwayLine, runwayPolygon } from '../nav/points'

  let map: MLMap | undefined
  let ready = $state(0)
  const empty: GeoJSON.FeatureCollection = { type: 'FeatureCollection', features: [] }
  const VIOLET = '#7b3fe4'

  function install() {
    if (!map || map.getSource('upt-pts')) return
    for (const id of ['upt-pts', 'upt-strips', 'upt-lines']) map.addSource(id, { type: 'geojson', data: empty })
    map.addLayer({ id: 'upt-strips', type: 'fill', source: 'upt-strips', paint: { 'fill-color': VIOLET, 'fill-opacity': 0.85 } })
    map.addLayer({ id: 'upt-lines', type: 'line', source: 'upt-lines', paint: { 'line-color': VIOLET, 'line-width': 3, 'line-opacity': 0.9 }, layout: { 'line-cap': 'round' } })
    map.addLayer({
      id: 'upt-pts', type: 'circle', source: 'upt-pts',
      paint: { 'circle-color': ['case', ['==', ['get', 'kind'], 'strip'], '#ffffff', VIOLET], 'circle-radius': 6.5, 'circle-stroke-color': VIOLET, 'circle-stroke-width': 2.5 },
    })
    map.addLayer({
      id: 'upt-label', type: 'symbol', source: 'upt-pts',
      layout: { 'text-field': ['get', 'label'], 'text-font': ['Noto Sans Bold'], 'text-size': 12, 'text-offset': [0, 1.2], 'text-anchor': 'top', 'text-allow-overlap': true },
      paint: { 'text-color': VIOLET, 'text-halo-color': '#ffffff', 'text-halo-width': 1.6 },
    })
    ready++
  }

  $effect(() => {
    ready
    const list = points.all
    const pts: GeoJSON.Feature[] = []
    const polys: GeoJSON.Feature[] = []
    const lines: GeoJSON.Feature[] = []
    for (const p of list) {
      const rwys = allRunways(p)
      const label = p.kind === 'strip' && rwys.length ? `${p.name || 'Strip'}  ${rwys.map((r) => designator(r.headingDeg)).join(' ')}` : p.name
      pts.push({ type: 'Feature', properties: { id: p.id, kind: p.kind, label }, geometry: { type: 'Point', coordinates: [p.lon, p.lat] } })
      for (const r of rwys) {
        polys.push({ type: 'Feature', properties: { id: p.id }, geometry: { type: 'Polygon', coordinates: [runwayPolygon(r)] } })
        lines.push({ type: 'Feature', properties: { id: p.id }, geometry: { type: 'LineString', coordinates: runwayLine(r) } })
      }
    }
    const fc = (features: GeoJSON.Feature[]): GeoJSON.FeatureCollection => ({ type: 'FeatureCollection', features })
    ;(map?.getSource('upt-pts') as GeoJSONSource | undefined)?.setData(fc(pts))
    ;(map?.getSource('upt-strips') as GeoJSONSource | undefined)?.setData(fc(polys))
    ;(map?.getSource('upt-lines') as GeoJSONSource | undefined)?.setData(fc(lines))
  })

  // "show me where it is" from the list
  let lastFly = 0
  $effect(() => {
    const rev = points.flyRev
    if (!map || rev === lastFly || !points.flyTo) return
    lastFly = rev
    map.flyTo({ center: [points.flyTo.lon, points.flyTo.lat], zoom: Math.max(map.getZoom(), 13), duration: 800 })
  })

  // clicking the map places a point when asked to
  $effect(() => {
    if (!map) return
    map.getCanvas().style.cursor = points.placing ? 'crosshair' : ''
  })

  function onClick(e: MapMouseEvent) {
    if (points.placing) {
      const kind = points.placing
      points.placing = null
      points.draft = points.blank(kind, +e.lngLat.lat.toFixed(5), +e.lngLat.lng.toFixed(5))
      app.panel = 'points'
      return true
    }
    if (!map?.getLayer('upt-pts')) return false
    const hit = map.queryRenderedFeatures([[e.point.x - 8, e.point.y - 8], [e.point.x + 8, e.point.y + 8]], { layers: ['upt-pts', 'upt-strips'] })[0]
    if (!hit) return false
    const p = points.all.find((x) => x.id === (hit.properties as any).id)
    if (!p) return false
    points.draft = structuredClone($state.snapshot(p))
    app.panel = 'points'
    return true
  }

  onMount(() => {
    points.sync()
    // the phone may have added or changed some since
    const poll = setInterval(() => document.visibilityState === 'visible' && points.sync(), 60_000)
    const wait = setInterval(() => {
      if (!mapRef.map) return
      clearInterval(wait)
      map = mapRef.map
      if (map.isStyleLoaded()) install()
      map.on('styledata', () => install())
      mapRef.onMapClick = onClick
    }, 50)
    return () => {
      clearInterval(wait)
      clearInterval(poll)
      if (mapRef.onMapClick === onClick) mapRef.onMapClick = undefined
    }
  })
</script>
