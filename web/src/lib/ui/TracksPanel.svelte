<script lang="ts">
  // Breadcrumb tracks: open a GPX, KML (FltPlan Go, Google Earth), CSV JSON or plain text file, or one the phone
  // saved to the server, and replay it on the map (chart/TrackLayer.svelte has the controls).
  import { FileUp, Play, Trash2, CloudUpload, X } from '@lucide/svelte'
  import { onMount } from 'svelte'
  import PanelShell from './PanelShell.svelte'
  import { api } from '../api'
  import { toast } from '../stores/app.svelte'
  import { replay } from '../stores/tracks.svelte'
  import { parseTrack, toGpx, trackDistanceNm, type TrackMeta } from '../nav/tracks'

  let list = $state<TrackMeta[]>([])
  let error = $state('')
  let busy = $state(false)
  let input: HTMLInputElement
  /** the loaded track is from this file, not yet on the server */
  let fromFile = $state(false)
  let sent = $state(false)

  async function refresh() {
    try {
      list = await api.tracks()
      error = ''
    } catch (e) {
      error = (e as Error).message
    }
  }
  onMount(refresh)

  async function pick(e: Event) {
    const f = (e.target as HTMLInputElement).files?.[0]
    ;(e.target as HTMLInputElement).value = ''
    if (!f) return
    const t = parseTrack(await f.text(), f.name)
    if (t.points.length < 2) return toast("That file has no positions in it (GPX, KML, CSV, JSON and plain text lists of latitude and longitude work)")
    fromFile = true
    sent = false
    replay.load(t)
    toast(`Loaded ${t.name}: ${t.points.length.toLocaleString()} points`)
  }

  async function open(m: TrackMeta) {
    busy = true
    try {
      const t = parseTrack(await api.trackGpx(m.id), m.name)
      t.name = m.name
      fromFile = false
      replay.load(t)
    } catch (e) {
      toast(`Couldn't open it: ${(e as Error).message}`)
    } finally {
      busy = false
    }
  }

  async function send() {
    const t = replay.track
    if (!t) return
    const m: TrackMeta = { id: `t-${Date.now()}`, name: t.name, startedAt: t.points.find((p) => p.t)?.t ?? Date.now(), points: t.points.length, distanceNm: trackDistanceNm(t.points) }
    try {
      await api.saveTrack(m, toGpx(t))
      sent = true
      toast('Saved to the server: the phone can get it from its Tracks tab')
      refresh()
    } catch (e) {
      toast(`Couldn't save it: ${(e as Error).message}`)
    }
  }

  async function remove(m: TrackMeta) {
    if (!confirm(`Delete "${m.name}" from the server?`)) return
    try {
      await api.deleteTrack(m.id)
      list = list.filter((x) => x.id !== m.id)
    } catch (e) {
      toast(`Couldn't delete it: ${(e as Error).message}`)
    }
  }

  const when = (ms: number) => (ms ? new Date(ms).toLocaleString([], { dateStyle: 'medium', timeStyle: 'short' }) : '')
</script>

<PanelShell title="Tracks" subtitle="Breadcrumbs from the phone or FltPlan Go, replayed on the map">
  <div class="section-title">Open a file</div>
  <input bind:this={input} type="file" accept=".gpx,.kml,.csv,.json,.txt,application/gpx+xml,application/vnd.google-earth.kml+xml,text/csv,application/json" onchange={pick} hidden />
  <button class="btn primary" onclick={() => input.click()}><FileUp size={14} /> Open GPX, KML, CSV, JSON or text</button>
  <p class="faint note">FltPlan Go: share or export a track log, then open the file here.</p>

  {#if replay.track}
    <div class="section-title">On the map</div>
    <div class="cur">
      <div class="nm">{replay.track.name}</div>
      <div class="faint">{replay.track.points.length.toLocaleString()} points · {trackDistanceNm(replay.track.points).toFixed(1)} NM</div>
      <div class="row">
        {#if fromFile && !sent}<button class="btn" onclick={send}><CloudUpload size={14} /> Save to server</button>{/if}
        <button class="btn ghost" onclick={() => replay.close()}><X size={14} /> Close replay</button>
      </div>
    </div>
  {/if}

  <div class="section-title">Saved on the server</div>
  {#if error}<p class="err">{error}</p>{/if}
  {#if !list.length && !error}<p class="faint note">None yet. Tracks the phone records are sent here, and so are files saved from this page.</p>{/if}
  {#each list as m (m.id)}
    <div class="item">
      <div class="info">
        <div class="nm">{m.name}</div>
        <div class="faint">{when(m.startedAt)} · {m.distanceNm.toFixed(1)} NM · {m.points.toLocaleString()} pts</div>
      </div>
      <button class="btn ghost ico" title="Replay" disabled={busy} onclick={() => open(m)}><Play size={14} /></button>
      <button class="btn ghost ico" title="Delete from the server" onclick={() => remove(m)}><Trash2 size={14} /></button>
    </div>
  {/each}
</PanelShell>

<style>
  .note {
    margin: 8px 0 0;
    font-size: 12px;
  }
  .err {
    color: var(--bad, #d23a3a);
    font-size: 13px;
  }
  .cur {
    display: grid;
    gap: 4px;
  }
  .row {
    display: flex;
    gap: 6px;
    margin-top: 6px;
    flex-wrap: wrap;
  }
  .item {
    display: flex;
    align-items: center;
    gap: 4px;
    padding: 6px 0;
    border-bottom: 1px solid var(--border, rgba(128, 128, 128, 0.2));
  }
  .info {
    flex: 1;
    min-width: 0;
  }
  .nm {
    font-weight: 600;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
</style>
