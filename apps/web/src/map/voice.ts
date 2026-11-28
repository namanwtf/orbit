/**
 * Spoken guidance from Valhalla's voiceInstructions via the Web Speech API.
 * Each prompt has a trigger distance; when the car passes it we speak the most
 * recent prompt only (at high playback speeds older ones are skipped).
 */
import type { VoicePrompt } from '../nav/route';

export class VoiceGuide {
  muted = false;
  private next = 0;
  private readonly synth = typeof speechSynthesis === 'undefined' ? null : speechSynthesis;

  constructor(
    private readonly prompts: VoicePrompt[],
    startAt: number,
  ) {
    while (this.next < prompts.length && prompts[this.next]!.at < startAt) this.next++;
  }

  get available(): boolean {
    return this.synth !== null;
  }

  setMuted(muted: boolean): void {
    this.muted = muted;
    if (muted) this.synth?.cancel();
  }

  update(travelled: number): void {
    let due: VoicePrompt | undefined;
    while (this.next < this.prompts.length && this.prompts[this.next]!.at <= travelled) {
      due = this.prompts[this.next++];
    }
    if (!due || this.muted || !this.synth) return;
    this.synth.cancel();
    const u = new SpeechSynthesisUtterance(due.text);
    u.lang = 'en-IN';
    u.rate = 1.05;
    this.synth.speak(u);
  }

  /** One-off announcement (camera warning etc.), unless muted. */
  say(text: string): void {
    if (this.muted || !this.synth) return;
    const u = new SpeechSynthesisUtterance(text);
    u.lang = 'en-IN';
    u.rate = 1.05;
    this.synth.speak(u);
  }

  destroy(): void {
    this.synth?.cancel();
  }
}
