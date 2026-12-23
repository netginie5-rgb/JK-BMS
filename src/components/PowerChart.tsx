import { useEffect, useRef } from 'react';

interface PowerChartProps {
  history: number[];
}

export function PowerChart({ history }: PowerChartProps) {
  const canvasRef = useRef<HTMLCanvasElement | null>(null);

  useEffect(() => {
    const cv = canvasRef.current;
    if (!cv || history.length < 2) return;
    const render = () => {
      const dpr = window.devicePixelRatio || 1;
      const w = cv.clientWidth;
      const h = cv.clientHeight;
      if (w <= 0 || h <= 0) return;
      cv.width = w * dpr;
      cv.height = h * dpr;
      const ctx = cv.getContext('2d');
      if (!ctx) return;
      ctx.scale(dpr, dpr);
      ctx.clearRect(0, 0, w, h);

      const padL = 54;
      const padR = 12;
      const padT = 14;
      const padB = 20;
      const pw = w - padL - padR;
      const ph = h - padT - padB;
      const mid = padT + ph / 2;
      const rawMax = Math.max(200, ...history.map(Math.abs));
      const peak = Math.ceil(rawMax / 100) * 100;

      const xOf = (i: number) => padL + (i / (history.length - 1)) * pw;
      const yOf = (v: number) => mid - (v / peak) * (ph / 2);

      ctx.font = '10px "JetBrains Mono", monospace';
      ctx.textAlign = 'right';
      ctx.textBaseline = 'middle';

      [peak, peak / 2, 0, -peak / 2, -peak].forEach((lvl) => {
        const y = yOf(lvl);
        ctx.strokeStyle = lvl === 0 ? 'rgba(230,236,242,0.28)' : 'rgba(139,153,171,0.14)';
        ctx.lineWidth = lvl === 0 ? 1.2 : 1;
        ctx.setLineDash(lvl === 0 ? [] : [3, 4]);
        ctx.beginPath();
        ctx.moveTo(padL, y);
        ctx.lineTo(w - padR, y);
        ctx.stroke();

        ctx.fillStyle = lvl === 0 ? '#f8fafc' : '#94a3b8';
        const lbl = Math.abs(lvl) >= 1000 ? `${(lvl / 1000).toFixed(1)}kW` : `${Math.round(lvl)}W`;
        ctx.fillText(`${lvl > 0 ? '+' : ''}${lbl}`, padL - 8, y);
      });
      ctx.setLineDash([]);

      // Charge fill (above 0W)
      ctx.save();
      ctx.beginPath();
      ctx.rect(padL, padT, pw, ph / 2);
      ctx.clip();
      ctx.beginPath();
      ctx.moveTo(xOf(0), mid);
      history.forEach((v, i) => ctx.lineTo(xOf(i), yOf(v)));
      ctx.lineTo(xOf(history.length - 1), mid);
      ctx.closePath();
      ctx.fillStyle = 'rgba(16, 185, 129, 0.16)';
      ctx.fill();
      ctx.restore();

      // Discharge fill (below 0W)
      ctx.save();
      ctx.beginPath();
      ctx.rect(padL, mid, pw, ph / 2);
      ctx.clip();
      ctx.beginPath();
      ctx.moveTo(xOf(0), mid);
      history.forEach((v, i) => ctx.lineTo(xOf(i), yOf(v)));
      ctx.lineTo(xOf(history.length - 1), mid);
      ctx.closePath();
      ctx.fillStyle = 'rgba(244, 63, 94, 0.18)';
      ctx.fill();
      ctx.restore();

      // Primary line — matches live energy direction
      const lastV = history[history.length - 1];
      ctx.strokeStyle = lastV > 5 ? '#10b981' : lastV < -5 ? '#f43f5e' : '#f59e0b';
      ctx.lineWidth = 2.25;
      ctx.lineJoin = 'round';
      ctx.lineCap = 'round';
      ctx.beginPath();
      history.forEach((v, i) => {
        const x = xOf(i);
        const y = yOf(v);
        if (i === 0) ctx.moveTo(x, y);
        else ctx.lineTo(x, y);
      });
      ctx.stroke();

      // Latest sample point
      ctx.fillStyle = lastV > 5 ? '#10b981' : lastV < -5 ? '#f43f5e' : '#f59e0b';
      ctx.beginPath();
      ctx.arc(xOf(history.length - 1), yOf(lastV), 3.5, 0, Math.PI * 2);
      ctx.fill();

      ctx.fillStyle = '#94a3b8';
      ctx.textAlign = 'left';
      ctx.textBaseline = 'bottom';
      ctx.fillText(`Older (${history.length} pts)`, padL, h - 2);
      ctx.textAlign = 'right';
      ctx.fillText(`Now ${lastV >= 0 ? '+' : ''}${Math.round(lastV)} W`, w - padR, h - 2);
    };

    render();
    const ro = new ResizeObserver(render);
    ro.observe(cv);
    return () => ro.disconnect();
  }, [history]);

  if (history.length < 2) {
    return (
      <div className="flex h-[160px] items-center justify-center rounded-lg border border-[#24344d] bg-[#070c16] text-xs text-[#94a3b8]">
        Power trend updates automatically once live frames arrive.
      </div>
    );
  }

  return (
    <canvas
      ref={canvasRef}
      className="block h-[170px] w-full rounded-lg border border-[#24344d] bg-[#070c16]"
    />
  );
}
