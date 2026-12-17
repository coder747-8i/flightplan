<script lang="ts">
  // The owner's own waypoints and landing strips. They are kept on the server, so the phone app
  // (Points tab) shows the same list; strips draw to scale on the map.
  import { MapPin, Plane, Plus, Trash2, Crosshair } from '@lucide/svelte'
  import PanelShell from './PanelShell.svelte'
  import { points } from '../stores/points.svelte'
  import { mapRef } from '../chart/mapRef'
  import { toast } from '../stores/app.svelte'
  import { SURFACES, allRunways, designator, type Runway, type UserPoint } from '../nav/points'

  const d = $derived(points.draft)

  function startAtCenter(kind: 'waypoint' | 'strip') {
    const c = mapRef.map?.getCenter()
    points.draft = points.blank(kind, +(c?.lat ?? 39).toFixed(5), +(c?.lng ?? -98).toFixed(5))
    if (kind === 'strip') points.draft.runways = [{ lat: points.draft.lat, lon: points.draft.lon, headingDeg: 0, lengthFt: 3000, widthFt: 50 }]
  }

  function pick(kind: 'waypoint' | 'strip') {
    points.placing = kind
    toast(`Click the map where the ${kind === 'strip' ? 'landing strip' : 'waypoint'} goes`)
  }

  function addRunway() {
    if (!d) return
    d.runways = [...d.runways, { lat: d.lat, lon: d.lon, headingDeg: 0, lengthFt: 3000, widthFt: 50 }]
  }

  function save() {
    if (!d) return
    if (!d.name.trim()) return toast('Give it a name')
    const p: UserPoint = $state.snapshot(d) as UserPoint
    p.name = p.name.trim()
    if (p.kind === 'strip') {
      // the first runway also fills the single heading and length an older phone app reads
      const first = p.runways[0]
      p.headingDeg = first?.headingDeg ?? null
      p.lengthFt = first?.lengthFt ?? null
      p.widthFt = first?.widthFt ?? null
    } else {
      p.runways = []
    }
    points.save(p)
    points.draft = null
    toast('Saved: the phone gets it at its next sync')
  }

  function remove() {
    if (!d || !confirm(`Delete "${d.name || 'this point'}"?`)) return
    points.remove(d.id)
    points.draft = null
  }

  const num = (e: Event) => {
    const v = (e.currentTarget as HTMLInputElement).value
    return v === '' ? null : +v
  }
  const rwyLabel = (r: Runway) => designator(r.headingDeg)
</script>

<PanelShell title="My places" subtitle="Your own waypoints and landing strips, shared with the phone">
  {#if d}
    <div class="section-title">{d.kind === 'strip' ? 'Landing strip' : 'Waypoint'}</div>
    <div class="form">
      <label><span class="faint">Name</span><input class="field" bind:value={d.name} placeholder="Ranch strip" /></label>
      <div class="two">
        <label><span class="faint">Latitude</span><input class="field num" type="number" step="0.00001" bind:value={d.lat} /></label>
        <label><span class="faint">Longitude</span><input class="field num" type="number" step="0.00001" bind:value={d.lon} /></label>
      </div>
      <label><span class="faint">Elevation (ft)</span><input class="field num" type="number" value={d.elevFt ?? ''} oninput={(e) => (d.elevFt = num(e))} /></label>
      {#if d.kind === 'strip'}
        <div class="section-title">Runways</div>
        {#each d.runways as r, i}
          <div class="rwy">
            <div class="rhead"><b>{rwyLabel(r)}</b><button class="btn ghost ico" title="Remove runway" onclick={() => (d.runways = d.runways.filter((_, k) => k !== i))}><Trash2 size={13} /></button></div>
            <div class="three">
              <label><span class="faint">Heading °T</span><input class="field num" type="number" min="0" max="360" bind:value={r.headingDeg} /></label>
              <label><span class="faint">Length ft</span><input class="field num" type="number" min="100" bind:value={r.lengthFt} /></label>
              <label><span class="faint">Width ft</span><input class="field num" type="number" min="10" value={r.widthFt ?? ''} oninput={(e) => (r.widthFt = num(e))} /></label>
            </div>
          </div>
        {/each}
        <button class="btn" onclick={addRunway}><Plus size={14} /> Add a runway</button>
        <div class="chips">
          {#each SURFACES as s}<button class="chip" class:on={d.surface === s} onclick={() => (d.surface = d.surface === s ? '' : s)}>{s}</button>{/each}
        </div>
        <p class="faint note">The strip is drawn to scale on the map along its heading, centered on its point.</p>
      {/if}
      <label><span class="faint">Notes</span><textarea class="field" rows="3" bind:value={d.notes}></textarea></label>
      <div class="row">
        <button class="btn primary" onclick={save}>Save</button>
        <button class="btn ghost" onclick={() => (points.draft = null)}>Cancel</button>
        {#if points.all.some((p) => p.id === d.id)}<button class="btn ghost" onclick={remove}><Trash2 size={14} /> Delete</button>{/if}
      </div>
    </div>
  {:else}
    <div class="row">
      <button class="btn primary" onclick={() => pick('waypoint')}><MapPin size={14} /> Waypoint…</button>
      <button class="btn" onclick={() => pick('strip')}><Plane size={14} /> Landing strip…</button>
    </div>
    <div class="row">
      <button class="btn ghost" onclick={() => startAtCenter('waypoint')}><Crosshair size={14} /> At map center</button>
      <button class="btn ghost" onclick={() => startAtCenter('strip')}><Crosshair size={14} /> Strip at center</button>
    </div>
    <p class="faint note">"…" lets you click the map where it goes. Click one on the map to edit it.</p>
    {#if points.error}<p class="err">Couldn't reach the server: {points.error}</p>{/if}
    {#if !points.all.length}<p class="faint note">None yet.</p>{/if}
    {#each points.all as p (p.id)}
      <div class="item">
        <button class="info" onclick={() => points.fly(p.lat, p.lon)} title="Show on the map">
          <div class="nm">{p.name}</div>
          <div class="faint">
            {p.kind === 'strip' ? `Strip ${allRunways(p).map((r) => designator(r.headingDeg)).join(', ')}` : 'Waypoint'} · {p.lat.toFixed(4)}, {p.lon.toFixed(4)}
          </div>
        </button>
        <button class="btn ghost" onclick={() => (points.draft = structuredClone($state.snapshot(p)))}>Edit</button>
      </div>
    {/each}
  {/if}
</PanelShell>

<style>
  .form {
    display: grid;
    gap: 8px;
  }
  label {
    display: grid;
    gap: 2px;
  }
  .two {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 8px;
  }
  .three {
    display: grid;
    grid-template-columns: 1fr 1fr 1fr;
    gap: 6px;
  }
  .rwy {
    border: 1px solid var(--border, rgba(128, 128, 128, 0.25));
    border-radius: 8px;
    padding: 8px;
    display: grid;
    gap: 6px;
  }
  .rhead {
    display: flex;
    justify-content: space-between;
    align-items: center;
  }
  .row,
  .chips {
    display: flex;
    gap: 6px;
    flex-wrap: wrap;
    margin: 6px 0;
  }
  .note {
    font-size: 12px;
    margin: 6px 0;
  }
  .err {
    color: var(--bad, #d23a3a);
    font-size: 13px;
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
    text-align: left;
    background: none;
    border: 0;
    padding: 0;
    color: inherit;
    cursor: pointer;
  }
  .nm {
    font-weight: 600;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
</style>
