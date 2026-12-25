import { WindowPlacementBounds, WorkspaceLayoutMode } from '../shared/contracts';

export interface DisplayWorkArea {
  x: number;
  y: number;
  width: number;
  height: number;
}

export function parseResolutionRatio(resolution: string | null): number | null {
  if (!resolution) return null;
  const m = /^(\d{3,4})x(\d{3,4})$/.exec(resolution.trim());
  if (!m) return null;
  const w = Number(m[1]);
  const h = Number(m[2]);
  if (!Number.isFinite(w) || !Number.isFinite(h) || w <= 0 || h <= 0) return null;
  return w / h;
}

export function computeWindowBoundsForSlot(
  workArea: DisplayWorkArea,
  slotIndex: number,
  totalSlots: number,
  layout: WorkspaceLayoutMode,
  resolutionHint: string | null,
): WindowPlacementBounds | undefined {
  if (layout === 'default' || totalSlots <= 0) {
    return undefined;
  }

  const margin = 18;
  const gap = 16;
  const usableW = Math.max(600, workArea.width - margin * 2);
  const usableH = Math.max(500, workArea.height - margin * 2);
  const ratio = parseResolutionRatio(resolutionHint) ?? 0.56;

  if (layout === 'cascade') {
    const offset = (slotIndex % 5) * 38;
    const targetH = Math.min(usableH - 40, Math.round(usableH * 0.86));
    const targetW = Math.max(360, Math.min(Math.round(usableW * 0.65), Math.round(targetH * ratio)));
    return {
      x: workArea.x + margin + offset,
      y: workArea.y + margin + offset,
      width: targetW,
      height: targetH,
    };
  }

  if (layout === 'focus_primary') {
    if (totalSlots === 1 || slotIndex === 0) {
      const heroAreaW = totalSlots === 1 ? usableW : Math.round(usableW * 0.62);
      const heroH = Math.max(460, usableH - 24);
      const heroW = Math.min(heroAreaW, Math.max(360, Math.round(heroH * ratio)));
      return {
        x: workArea.x + margin + Math.max(0, Math.floor((heroAreaW - heroW) / 2)),
        y: workArea.y + margin + 12,
        width: heroW,
        height: heroH,
      };
    }
    const rightColX = workArea.x + margin + Math.round(usableW * 0.62) + gap;
    const rightColW = Math.max(300, usableW - Math.round(usableW * 0.62) - gap);
    const rightCount = Math.max(1, totalSlots - 1);
    const rightSlotH = Math.max(260, Math.floor((usableH - gap * (rightCount - 1)) / rightCount));
    const idx = slotIndex - 1;
    const w = Math.min(rightColW, Math.max(300, Math.round(rightSlotH * ratio)));
    return {
      x: rightColX + Math.max(0, Math.floor((rightColW - w) / 2)),
      y: workArea.y + margin + idx * (rightSlotH + gap),
      width: w,
      height: rightSlotH,
    };
  }

  if (layout === 'grid') {
    const count = Math.max(1, totalSlots);
    const cols = count <= 2 ? count : 2;
    const rows = Math.ceil(count / cols);
    const col = slotIndex % cols;
    const row = Math.floor(slotIndex / cols);
    const cellW = Math.max(320, Math.floor((usableW - gap * (cols - 1)) / cols));
    const cellH = Math.max(320, Math.floor((usableH - gap * (rows - 1)) / rows));
    const w = Math.min(cellW, Math.max(300, Math.round(cellH * ratio)));
    return {
      x: workArea.x + margin + col * (cellW + gap) + Math.max(0, Math.floor((cellW - w) / 2)),
      y: workArea.y + margin + row * (cellH + gap),
      width: w,
      height: cellH,
    };
  }

  // Side-by-side non-overlapping slots
  const count = Math.max(1, totalSlots);
  const slotW = Math.max(340, Math.floor((usableW - gap * (count - 1)) / count));
  const slotH = Math.max(460, usableH - 24);
  const idealW = Math.round(slotH * ratio);
  const width = Math.min(slotW, Math.max(360, idealW));
  const x = workArea.x + margin + slotIndex * (slotW + gap) + Math.max(0, Math.floor((slotW - width) / 2));
  const y = workArea.y + margin + 12;

  return {
    x,
    y,
    width,
    height: slotH,
  };
}
