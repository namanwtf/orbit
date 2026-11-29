/**
 * Battery-aware frame scheduler for navigation.
 *
 * MapLibre itself only redraws when something changes. What burns battery in a
 * nav app is the *driver* of change — a camera that is pushed every vsync. This
 * loop pushes frames only as often as the car visibly moves:
 *
 *  - frame rate is derived from on-screen speed (px/s) and capped (30 fps by
 *    default, 15 in battery-saver);
 *  - when the car is stopped and the camera has settled, the loop parks:
 *    no requestAnimationFrame at all, just a timer for when it should move again;
 *  - hidden tab / screen off → fully paused.
 *
 * `tick` returns how soon the next frame is needed.
 */

export type TickResult =
  /** Moving: render again within the frame budget for this on-screen speed. */
  | { kind: 'moving'; pxPerSecond: number }
  /** Parked: nothing changes on screen for `ms` milliseconds (Infinity = until woken). */
  | { kind: 'parked'; ms: number };

export interface FrameLoopOptions {
  maxFps: number;
  minFps: number;
  /** Called with real elapsed seconds since the previous tick. */
  tick: (dt: number) => TickResult;
}

export interface FrameStats {
  ticks: number;
  parkedMs: number;
  fpsCap: number;
  state: 'running' | 'parked' | 'paused' | 'stopped';
}

export class FrameLoop {
  readonly stats: FrameStats = { ticks: 0, parkedMs: 0, fpsCap: 0, state: 'stopped' };
  private raf = 0;
  private timer: ReturnType<typeof setTimeout> | undefined;
  private last = 0;
  private minInterval = 0;
  private parkedSince = 0;
  private paused = false;
  private running = false;

  constructor(private opts: FrameLoopOptions) {
    document.addEventListener('visibilitychange', this.onVisibility);
  }

  setMaxFps(fps: number): void {
    this.opts = { ...this.opts, maxFps: fps };
  }

  start(): void {
    if (this.running) return;
    this.running = true;
    this.last = performance.now();
    this.schedule(0);
  }

  stop(): void {
    this.running = false;
    this.clear();
    this.stats.state = 'stopped';
  }

  /** User pause (simulation paused). */
  setPaused(paused: boolean): void {
    this.paused = paused;
    if (paused) {
      this.clear();
      this.stats.state = 'paused';
    } else if (this.running) {
      this.last = performance.now();
      this.schedule(0);
    }
  }

  /** Something external changed (e.g. playback speed): render soon. */
  wake(): void {
    if (!this.running || this.paused || document.hidden) return;
    if (this.stats.state === 'parked') this.endPark();
    this.clear();
    this.schedule(0);
  }

  destroy(): void {
    this.stop();
    document.removeEventListener('visibilitychange', this.onVisibility);
  }

  private onVisibility = () => {
    if (!this.running || this.paused) return;
    if (document.hidden) {
      this.clear();
      this.stats.state = 'paused';
    } else {
      this.last = performance.now();
      this.schedule(0);
    }
  };

  private clear(): void {
    cancelAnimationFrame(this.raf);
    this.raf = 0;
    if (this.timer) clearTimeout(this.timer);
    this.timer = undefined;
  }

  private endPark(): void {
    this.stats.parkedMs += performance.now() - this.parkedSince;
  }

  private schedule(delayMs: number): void {
    if (delayMs <= 0) {
      this.raf = requestAnimationFrame(this.frame);
    } else {
      this.timer = setTimeout(() => {
        this.timer = undefined;
        this.raf = requestAnimationFrame(this.frame);
      }, delayMs);
    }
  }

  private frame = (now: number) => {
    this.raf = 0;
    if (!this.running || this.paused) return;
    // Frame-rate cap: skip vsyncs that come sooner than the budget allows.
    if (now - this.last < this.minInterval - 1) {
      this.raf = requestAnimationFrame(this.frame);
      return;
    }
    const wasParked = this.stats.state === 'parked';
    if (wasParked) this.endPark();
    // Cap dt for normal frames (a janky frame shouldn't teleport the car), but
    // not when waking from a park: the parked time really did pass.
    const dt = Math.min(wasParked ? 60 : 0.25, (now - this.last) / 1000);
    this.last = now;
    this.stats.ticks++;
    const r = this.opts.tick(dt);
    if (r.kind === 'parked') {
      this.stats.state = 'parked';
      this.parkedSince = performance.now();
      if (Number.isFinite(r.ms)) this.schedule(Math.max(16, r.ms));
      return;
    }
    this.stats.state = 'running';
    // ~1.5 px of movement per frame is visually smooth; faster costs battery for nothing.
    const fps = Math.min(this.opts.maxFps, Math.max(this.opts.minFps, r.pxPerSecond / 1.5));
    this.stats.fpsCap = Math.round(fps);
    this.minInterval = 1000 / fps;
    this.raf = requestAnimationFrame(this.frame);
  };
}
