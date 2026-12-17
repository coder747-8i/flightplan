// The track being replayed on the map (chart/TrackLayer.svelte draws it, ui/TracksPanel.svelte loads it).
import { TrackPlayer, type Track } from '../nav/tracks'

class Replay {
  track = $state.raw<Track | null>(null)
  player = $state.raw<TrackPlayer | null>(null)
  /** milliseconds into the track */
  pos = $state(0)
  playing = $state(false)
  /** replay speed, × real time */
  speed = $state(10)
  /** keep the map centered on the airplane */
  follow = $state(true)
  /** bumps when a new track is loaded, so the map flies to it */
  loadRev = $state(0)

  private timer: ReturnType<typeof setInterval> | undefined
  private last = 0

  load(t: Track) {
    this.stop()
    this.track = t
    this.player = new TrackPlayer(t.points)
    this.pos = 0
    this.follow = true
    this.loadRev++
    this.play()
  }

  play() {
    if (!this.player) return
    if (this.pos >= this.player.duration) this.pos = 0
    this.playing = true
    this.last = performance.now()
    clearInterval(this.timer)
    this.timer = setInterval(() => {
      const now = performance.now()
      const p = this.player
      if (!p) return this.stop()
      this.pos = Math.min(p.duration, this.pos + (now - this.last) * this.speed)
      this.last = now
      if (this.pos >= p.duration) this.stop()
    }, 50)
  }

  stop() {
    this.playing = false
    clearInterval(this.timer)
  }

  toggle() {
    if (this.playing) this.stop()
    else this.play()
  }

  seek(ms: number) {
    this.pos = ms
    this.follow = true
    this.last = performance.now()
  }

  close() {
    this.stop()
    this.track = null
    this.player = null
    this.pos = 0
  }
}

export const replay = new Replay()
