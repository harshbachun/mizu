export type GpsStatus = 'off' | 'waiting' | 'ok' | 'no speed' | 'denied' | 'unavailable'

/**
 * Speed from the phone's GPS. The accelerometer feels changes of speed but
 * not speed itself, so the speed gauge and the road need this. Positions
 * arrive about once a second; between them the last speed holds.
 */
export class GpsSpeed {
  /** m/s, or null with no fix or no speed in the fix. */
  speed: number | null = null
  /** Horizontal accuracy of the last fix, m. */
  accuracy: number | null = null
  status: GpsStatus = 'off'
  private listeners: ((s: GpsStatus) => void)[] = []

  onStatus(fn: (s: GpsStatus) => void) {
    this.listeners.push(fn)
  }

  start() {
    if (!('geolocation' in navigator)) return this.set('unavailable')
    this.set('waiting')
    navigator.geolocation.watchPosition(
      (p) => {
        this.accuracy = p.coords.accuracy
        const v = p.coords.speed
        this.speed = v == null || Number.isNaN(v) ? null : Math.max(0, v)
        this.set(this.speed == null ? 'no speed' : 'ok')
      },
      (e) => {
        this.speed = null
        this.set(e.code === e.PERMISSION_DENIED ? 'denied' : 'unavailable')
      },
      { enableHighAccuracy: true, maximumAge: 0, timeout: 20000 },
    )
  }

  private set(s: GpsStatus) {
    if (s === this.status) return
    this.status = s
    this.listeners.forEach((fn) => fn(s))
  }
}
