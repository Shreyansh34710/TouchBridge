import { describe, expect, it } from 'vitest';
import {
  parseAdbDevicesOutput,
  parseAdbMdnsOutput,
  parseGetpropOutput,
  parseWmSizeOutput,
} from '../src/main/adbService';

describe('ADB output parsing', () => {
  it('parses USB, Wi-Fi, mDNS TLS, unauthorized, and offline entries', () => {
    const sample = [
      'List of devices attached',
      '* daemon not running; starting now at tcp:5037',
      'TESTSERIALPHONE1            device usb:1048576X product:a07xddins model:SM_M076B device:a07x transport_id:28',
      '192.0.2.190:44465      device product:gta8xx model:SM_X205 device:gta8 transport_id:31',
      'ABC12345               unauthorized usb:1420000X transport_id:32',
      '192.0.2.56:38811        offline transport_id:33',
      'adb-TESTSERIALPHONE1-abc._adb-tls-connect._tcp device model:SM_M076B transport_id:34',
    ].join('\n');

    const lines = parseAdbDevicesOutput(sample);
    expect(lines).toHaveLength(5);

    expect(lines[0]).toMatchObject({
      adbSerial: 'TESTSERIALPHONE1',
      state: 'device',
      transportKind: 'usb',
      usbPortInfo: '1048576X',
      model: 'SM M076B',
      transportId: '28',
      wirelessEndpoint: null,
    });

    expect(lines[1]).toMatchObject({
      adbSerial: '192.0.2.190:44465',
      state: 'device',
      transportKind: 'wifi',
      wirelessEndpoint: '192.0.2.190:44465',
      model: 'SM X205',
      transportId: '31',
    });

    expect(lines[2]).toMatchObject({
      adbSerial: 'ABC12345',
      state: 'unauthorized',
      transportKind: 'usb',
    });

    expect(lines[3]).toMatchObject({
      adbSerial: '192.0.2.56:38811',
      state: 'offline',
      transportKind: 'wifi',
      wirelessEndpoint: '192.0.2.56:38811',
    });

    expect(lines[4]).toMatchObject({
      adbSerial: 'adb-TESTSERIALPHONE1-abc._adb-tls-connect._tcp',
      state: 'device',
      transportKind: 'wifi',
    });
  });

  it('parses getprop and wm size outputs cleanly', () => {
    const props = parseGetpropOutput(
      [
        '[ro.serialno]: [TESTSERIALTAB001]',
        '[ro.product.manufacturer]: [samsung]',
        '[ro.product.model]: [SM-X205]',
        '[ro.build.version.release]: [14]',
        '[ro.build.version.sdk]: [34]',
      ].join('\n'),
    );
    expect(props).toEqual({
      hardwareSerial: 'TESTSERIALTAB001',
      manufacturer: 'samsung',
      model: 'SM-X205',
      androidVersion: '14',
      sdkInt: 34,
    });

    expect(parseWmSizeOutput('Physical size: 1200x1920\n')).toBe('1200x1920');
    expect(parseWmSizeOutput('Physical size: 1200x1920\nOverride size: 1080x1728\n')).toBe(
      '1080x1728',
    );
  });

  it('parses adb mdns services output and handles empty lines', () => {
    const mdns = parseAdbMdnsOutput(
      'List of discovered mdns services\nadb-TESTSERIALPHONE1-7x9\t_adb-tls-connect._tcp\t192.0.2.56:39411\n',
    );
    expect(mdns).toEqual([
      {
        serviceName: 'adb-TESTSERIALPHONE1-7x9',
        regType: '_adb-tls-connect._tcp',
        hostPort: '192.0.2.56:39411',
      },
    ]);
    expect(parseAdbMdnsOutput('List of discovered mdns services\n')).toEqual([]);
  });
});
