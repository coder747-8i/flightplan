<script lang="ts">
  // The replayed track: the whole line, the part flown, the airplane, and the controls
  // (play / pause, scrubber, speed). The track comes from stores/tracks.svelte.ts.
  import * as maplibregl from 'maplibre-gl'
  import type { GeoJSONSource, Map as MLMap } from 'maplibre-gl'
  import { onMount } from 'svelte'
  import { Play, Pause, X } from '@lucide/svelte'
  import { mapRef } from './mapRef'
  import { replay } from '../stores/tracks.svelte'

  let map: MLMap | undefined
  let ready = $state(0)
  let marker: maplibregl.Marker | undefined
  const empty: GeoJSON.FeatureCollection = { type: 'FeatureCollection', features: [] }
  const speeds = [1, 2, 5, 10, 30, 60, 120]

  function install() {
    if (!map || map.getSource('trk-line')) return
    map.addSource('trk-line', { type: 'geojson', data: empty })
    map.addSource('trk-done', { type: 'geojson', data: empty })
    const paint = (color: string, width: number, opacity = 1) => ({ 'line-color': color, 'line-width': width, 'line-opacity': opacity })
    const layout = { 'line-cap': 'round', 'line-join': 'round' } as const
    map.addLayer({ id: 'trk-line', type: 'line', source: 'trk-line', layout, paint: paint('#00b8d4', 3, 0.75) })
    map.addLayer({ id: 'trk-done', type: 'line', source: 'trk-done', layout, paint: paint('#ff9100', 4.5) })
    ready++
  }

  const line = (c: [number, number][]): GeoJSON.FeatureCollection =>
    c.length >= 2 ? { type: 'FeatureCollection', features: [{ type: 'Feature', properties: {}, geometry: { type: 'LineString', coordinates: c } }] } : empty

  // the whole track, and the camera going to it when it is loaded
  $effect(() => {
    ready
    const p = replay.player
    ;(map?.getSource('trk-line') as GeoJSONSource | undefined)?.setData(line(p ? p.points.map((x) => [x.lon, x.lat]) : []))
    if (!p) {
      marker?.remove()
      marker = undefined
    }
  })
  let lastLoad = 0
  $effect(() => {
    const rev = replay.loadRev
    const p = replay.player
    if (!map || !p || rev === lastLoad) return
    lastLoad = rev
    const b = new maplibregl.LngLatBounds()
    for (const x of p.points) b.extend([x.lon, x.lat])
    map.fitBounds(b, { padding: { top: 80, bottom: 200, left: 120, right: 60 }, duration: 800, maxZoom: 13 })
  })

  // the part flown and the airplane
  const fix = $derived(replay.player?.at(replay.pos) ?? null)
  $effect(() => {
    ready
    const p = replay.player
    ;(map?.getSource('trk-done') as GeoJSONSource | undefined)?.setData(p ? line(p.upTo(replay.pos)) : empty)
    const f = fix
    if (!map || !f) return
    if (!marker) {
      const el = document.createElement('div')
      el.innerHTML = '<svg viewBox="0 0 24 24" width="30" height="30"><path d="M12 2 L19 20 L12 16 L5 20 Z" fill="#ff9100" stroke="#101418" stroke-width="1.6" stroke-linejoin="round"/></svg>'
      marker = new maplibregl.Marker({ element: el, rotationAlignment: 'map', pitchAlignment: 'map' }).setLngLat([f.lon, f.lat]).addTo(map)
    }
    marker.setLngLat([f.lon, f.lat]).setRotation(f.track)
    if (replay.follow && replay.playing && !map.getBounds().contains([f.lon, f.lat])) map.easeTo({ center: [f.lon, f.lat], duration: 300 })
    else if (replay.follow && replay.playing) map.setCenter([f.lon, f.lat])
  })

  const clock = (ms: number) => {
    const s = Math.floor(ms / 1000)
    const h = Math.floor(s / 3600)
    const m = String(Math.floor(s / 60) % 60).padStart(2, '0')
    const ss = String(s % 60).padStart(2, '0')
    return h ? `${h}:${m}:${ss}` : `${Math.floor(s / 60)}:${ss}`
  }

  onMount(() => {
    const wait = setInterval(() => {
      if (!mapRef.map) return
      clearInterval(wait)
      map = mapRef.map
      if (map.isStyleLoaded()) install()
      map.on('styledata', () => install())
      // dragging the map lets go of the airplane
      map.on('dragstart', () => (replay.follow = false))
    }, 50)
    return () => {
      clearInterval(wait)
      marker?.remove()
    }
  })
</script>

{#if replay.player}
  <div class="bar glass" role="group" aria-label="Track replay">
    <div class="top">
      <span class="title">{replay.track?.name}</span>
      <button class="btn ghost ico" title="Close replay" onclick={() => replay.close()}><X size={15} /></button>
    </div>
    <div class="ctl">
      <button class="btn primary ico play" title={replay.playing ? 'Pause' : 'Play'} onclick={() => replay.toggle()}>
        {#if replay.playing}<Pause size={16} />{:else}<Play size={16} />{/if}
      </button>
      <input type="range" min="0" max={replay.player.duration} step="100" value={replay.pos} oninput={(e) => replay.seek(+e.currentTarget.value)} aria-label="Position in the track" />
    </div>
    <div class="read num">
      <span>{clock(replay.pos)} / {clock(replay.player.duration)}</span>
      <span>
        {#if fix?.alt !== undefined}{fix.alt.toLocaleString()} ft{/if}
        {#if fix?.gs !== undefined} · {Math.round(fix.gs)} kt{/if}
        {#if fix} · {String(Math.round(fix.track) % 360).padStart(3, '0')}°T{/if}
      </span>
    </div>
    <div class="speeds">
      {#each speeds as s}
        <button class="chip" class:on={replay.speed === s} onclick={() => (replay.speed = s)}>{s}×</button>
      {/each}
    </div>
  </div>
{/if}

<style>
  .bar {
    position: absolute;
    left: 50%;
    bottom: 16px;
    transform: translateX(-50%);
    width: min(560px, calc(100% - 200px));
    padding: 8px 12px 10px;
    z-index: 25;
    display: grid;
    gap: 6px;
  }
  .top {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 8px;
  }
  .title {
    font-weight: 600;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .ctl {
    display: flex;
    align-items: center;
    gap: 10px;
  }
  .ctl input {
    flex: 1;
  }
  .play {
    width: 34px;
    height: 34px;
    border-radius: 50%;
    flex: none;
  }
  .read {
    display: flex;
    justify-content: space-between;
    font-size: 12.5px;
  }
  .speeds {
    display: flex;
    gap: 4px;
    flex-wrap: wrap;
  }
  .chip {
    border: 1px solid var(--border, rgba(128, 128, 128, 0.35));
    background: transparent;
    color: inherit;
    border-radius: 999px;
    padding: 2px 9px;
    font-size: 12px;
    cursor: pointer;
  }
  .chip.on {
    background: var(--accent);
    border-color: var(--accent);
    color: #fff;
  }
</style>
