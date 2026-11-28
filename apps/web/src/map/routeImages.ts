/**
 * Small icons drawn on a canvas at runtime (no sprite sheet to host):
 * a route chevron and a traffic-light badge.
 */
import type { Map as MLMap } from 'maplibre-gl';

const PR = 2; // draw at 2× for crisp icons on high-DPI screens

function draw(w: number, h: number, paint: (ctx: CanvasRenderingContext2D) => void): ImageData {
  const canvas = document.createElement('canvas');
  canvas.width = w * PR;
  canvas.height = h * PR;
  const ctx = canvas.getContext('2d')!;
  ctx.scale(PR, PR);
  paint(ctx);
  return ctx.getImageData(0, 0, w * PR, h * PR);
}

export function ensureRouteImages(map: MLMap): void {
  if (!map.hasImage('orbit-chevron')) {
    // Points along +x, which is the line direction for line-placed symbols.
    const img = draw(18, 18, (ctx) => {
      ctx.strokeStyle = 'rgba(255,255,255,0.92)';
      ctx.lineWidth = 3;
      ctx.lineCap = 'round';
      ctx.lineJoin = 'round';
      ctx.beginPath();
      ctx.moveTo(6, 4);
      ctx.lineTo(12, 9);
      ctx.lineTo(6, 14);
      ctx.stroke();
    });
    map.addImage('orbit-chevron', img, { pixelRatio: PR });
  }
  if (!map.hasImage('orbit-signal')) {
    const img = draw(34, 16, (ctx) => {
      ctx.fillStyle = '#0b0f17';
      ctx.strokeStyle = 'rgba(255,255,255,0.85)';
      ctx.lineWidth = 1.5;
      ctx.beginPath();
      ctx.roundRect(1, 1, 32, 14, 7);
      ctx.fill();
      ctx.stroke();
      ['#ef4444', '#eab308', '#22c55e'].forEach((c, i) => {
        ctx.fillStyle = c;
        ctx.beginPath();
        ctx.arc(9 + i * 8, 8, 3, 0, Math.PI * 2);
        ctx.fill();
      });
    });
    map.addImage('orbit-signal', img, { pixelRatio: PR });
  }
}
