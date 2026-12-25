import { describe, expect, it } from 'vitest';
import { encodeAdbInputTextArg } from '../src/main/adbService';
import { computeWindowBoundsForSlot } from '../src/main/workspaceArrangement';
import {
  validateApplyWorkspaceProfileRequest,
  validateUniversalKeyRequest,
  validateUniversalTextRequest,
} from '../src/shared/validation';

describe('D3 shared clipboard, universal input & workspace layouts', () => {
  it('encodes printable ASCII for adb input text cleanly and rejects control/non-ASCII', () => {
    expect(encodeAdbInputTextArg('hello world')).toBe("'hello%sworld'");
    expect(encodeAdbInputTextArg("it's $(id); rm -rf")).toBe("'it'\\''s%s$(id);%srm%s-rf'");
    expect(() => encodeAdbInputTextArg('hello \u0007 world')).toThrow();
    expect(() => encodeAdbInputTextArg('hello 🚀')).toThrow();
  });

  it('validates universal input requests strictly', () => {
    const okText = validateUniversalTextRequest({
      deviceKeys: ['TESTSERIALPHONE1', 'TESTSERIALPHONE1'],
      text: 'TouchBridge D3',
    });
    expect(okText.deviceKeys).toEqual(['TESTSERIALPHONE1']);
    expect(() =>
      validateUniversalKeyRequest({ deviceKeys: [], action: 'HOME' }),
    ).toThrow();
    expect(() =>
      validateUniversalKeyRequest({ deviceKeys: ['TESTSERIALPHONE1'], action: 'EXEC_ROOT' }),
    ).toThrow();
    expect(validateApplyWorkspaceProfileRequest({ profileId: 'dual_uhid_work' }).profileId).toBe(
      'dual_uhid_work',
    );
    expect(() => validateApplyWorkspaceProfileRequest({ profileId: 'invalid' })).toThrow();
  });

  it('computes non-overlapping focus_primary and grid window bounds', () => {
    const workArea = { x: 0, y: 25, width: 1512, height: 920 };
    const hero = computeWindowBoundsForSlot(workArea, 0, 2, 'focus_primary', '720x1600')!;
    const side = computeWindowBoundsForSlot(workArea, 1, 2, 'focus_primary', '1200x1920')!;
    expect(hero.x + hero.width).toBeLessThanOrEqual(side.x + 1);

    const g0 = computeWindowBoundsForSlot(workArea, 0, 2, 'grid', '720x1600')!;
    const g1 = computeWindowBoundsForSlot(workArea, 1, 2, 'grid', '1200x1920')!;
    expect(g0.x + g0.width).toBeLessThanOrEqual(g1.x);
  });
});
