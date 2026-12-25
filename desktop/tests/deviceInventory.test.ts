import { describe, expect, it } from 'vitest';
import {
  parseAdbDevicesOutput,
  QueriedDeviceMetadata,
  reconcilePhysicalDevices,
} from '../src/main/adbService';

describe('Physical device deduplication and state handling', () => {
  it('merges duplicate USB and Wi-Fi transports sharing the same hardware serial', () => {
    const raw = parseAdbDevicesOutput(
      [
        'TESTSERIALPHONE1      device usb:100X model:SM_M076B transport_id:1',
        '192.0.2.56:41223  device model:SM_M076B transport_id:2',
      ].join('\n'),
    );

    const meta = new Map<string, QueriedDeviceMetadata>([
      [
        'TESTSERIALPHONE1',
        {
          hardwareSerial: 'TESTSERIALPHONE1',
          manufacturer: 'samsung',
          model: 'SM-M076B',
          androidVersion: '16',
          sdkInt: 36,
          displayResolution: '720x1600',
        },
      ],
      [
        '192.0.2.56:41223',
        {
          hardwareSerial: 'TESTSERIALPHONE1',
          manufacturer: 'samsung',
          model: 'SM-M076B',
          androidVersion: '16',
          sdkInt: 36,
          displayResolution: '720x1600',
        },
      ],
    ]);

    const devices = reconcilePhysicalDevices(raw, meta, new Map());
    expect(devices).toHaveLength(1);
    expect(devices[0]).toMatchObject({
      deviceKey: 'TESTSERIALPHONE1',
      hardwareSerial: 'TESTSERIALPHONE1',
      duplicateTransportsDetected: true,
      primaryAdbSerial: 'TESTSERIALPHONE1',
      lastWirelessEndpoint: '192.0.2.56:41223',
      displayResolution: '720x1600',
    });
    expect(devices[0].transports).toHaveLength(2);
  });

  it('disambiguates multiple devices with identical model names', () => {
    const raw = parseAdbDevicesOutput(
      [
        'SER00000111 device usb:1X model:Pixel_8 transport_id:1',
        'SER00000222 device usb:2X model:Pixel_8 transport_id:2',
      ].join('\n'),
    );
    const meta = new Map<string, QueriedDeviceMetadata>([
      [
        'SER00000111',
        {
          hardwareSerial: 'SER00000111',
          manufacturer: 'google',
          model: 'Pixel 8',
          androidVersion: '15',
          sdkInt: 35,
          displayResolution: '1080x2400',
        },
      ],
      [
        'SER00000222',
        {
          hardwareSerial: 'SER00000222',
          manufacturer: 'google',
          model: 'Pixel 8',
          androidVersion: '15',
          sdkInt: 35,
          displayResolution: '1080x2400',
        },
      ],
    ]);

    const devices = reconcilePhysicalDevices(raw, meta, new Map());
    expect(devices).toHaveLength(2);
    expect(devices[0].displayName).toBe('Google Pixel 8 (000111)');
    expect(devices[1].displayName).toBe('Google Pixel 8 (000222)');
  });

  it('surfaces actionable guidance for unauthorized and offline endpoints and remembers wireless history', () => {
    const raw = parseAdbDevicesOutput(
      [
        'SER_UNAUTH   unauthorized usb:1X transport_id:1',
        '192.0.2.190:44465 offline transport_id:2',
      ].join('\n'),
    );
    const devices = reconcilePhysicalDevices(raw, new Map(), new Map());
    expect(devices).toHaveLength(2);
    expect(devices[0].needsAuthorization).toBe(true);
    expect(devices[0].actionableHint).toContain('Allow USB debugging');
    expect(devices[1].isOffline).toBe(true);
    expect(devices[1].actionableHint).toContain('rotated the Wireless Debugging port');
  });
});
