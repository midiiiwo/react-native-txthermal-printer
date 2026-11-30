import { requireOptionalNativeModule } from 'expo';

import { logoBoxFor } from './escpos/logo';
import { toMonochromeRaster } from './escpos/raster';
import type { GrayscaleImage, MonochromeRaster, ReceiptLayout } from './escpos/types';
import type {
  BluetoothState,
  ConnectionSnapshot,
  DiscoveredPrinter,
  PrinterErrorCode,
  PrinterSubscription,
  PrinterTarget,
  ThermalPrinterEvents,
  TxThermalPrinterNativeModule,
} from './printer.types';

const OptionalNativeThermalPrinter = requireOptionalNativeModule<TxThermalPrinterNativeModule>('TxThermalPrinter');

export const isPrinterModuleAvailable = OptionalNativeThermalPrinter !== null;

const moduleUnavailableError = () =>
  Object.assign(new Error('react-native-txthermal-printer is not linked in this build. Rebuild the native app.'), {
    code: 'ERR_UNSUPPORTED',
  });

const NativeThermalPrinter = new Proxy({} as TxThermalPrinterNativeModule, {
  get(_target, property) {
    if (!OptionalNativeThermalPrinter) throw moduleUnavailableError();
    const value = OptionalNativeThermalPrinter[property as keyof TxThermalPrinterNativeModule];
    return typeof value === 'function' ? value.bind(OptionalNativeThermalPrinter) : value;
  },
});

export const DEFAULT_NETWORK_PORT = 9100;
const DEFAULT_BLUETOOTH_SCAN_MS = 12000;
const DEFAULT_NETWORK_PROBE_MS = 300;

export const getBluetoothState = (): Promise<BluetoothState> => NativeThermalPrinter.getBluetoothState();

export const startBluetoothScan = (timeoutMs: number = DEFAULT_BLUETOOTH_SCAN_MS): Promise<void> =>
  NativeThermalPrinter.startBluetoothScan(timeoutMs);

export const stopBluetoothScan = (): void => NativeThermalPrinter.stopBluetoothScan();

export const scanNetwork = (
  port: number = DEFAULT_NETWORK_PORT,
  timeoutMs: number = DEFAULT_NETWORK_PROBE_MS,
): Promise<DiscoveredPrinter[]> => NativeThermalPrinter.scanNetwork(port, timeoutMs);

export const scanUsb = (): Promise<DiscoveredPrinter[]> => NativeThermalPrinter.scanUsb();

export const connect = (target: PrinterTarget): Promise<void> =>
  NativeThermalPrinter.connect({
    ...target,
    port: target.transport === 'network' ? target.port ?? DEFAULT_NETWORK_PORT : undefined,
  });

export const write = (data: Uint8Array): Promise<void> => NativeThermalPrinter.write(data);

export const disconnect = (): Promise<void> => NativeThermalPrinter.disconnect();

export const loadGrayscaleImage = (uri: string, maxWidth: number, maxHeight: number): Promise<GrayscaleImage> =>
  NativeThermalPrinter.loadGrayscaleImage(uri, maxWidth, maxHeight);

export const getConnectionState = (): ConnectionSnapshot => NativeThermalPrinter.getConnectionState();

export const addListener = <EventName extends keyof ThermalPrinterEvents>(
  eventName: EventName,
  listener: ThermalPrinterEvents[EventName],
): PrinterSubscription => NativeThermalPrinter.addListener(eventName, listener);

export const getPrinterErrorCode = (error: unknown): PrinterErrorCode | null => {
  if (typeof error === 'object' && error !== null && 'code' in error && typeof error.code === 'string') {
    return error.code.startsWith('ERR_') ? (error.code as PrinterErrorCode) : null;
  }
  return null;
};

const ensureConnected = async (target: PrinterTarget): Promise<void> => {
  const current = getConnectionState();
  if (current.state === 'connected' && current.address === target.address) return;
  await connect(target);
};

export const print = async (target: PrinterTarget, bytes: Uint8Array): Promise<void> => {
  await ensureConnected(target);
  try {
    await write(bytes);
  } catch (error) {
    if (getPrinterErrorCode(error) !== 'ERR_NOT_CONNECTED') throw error;
    await connect(target);
    await write(bytes);
  }
};

export const loadRaster = async (uri: string, maxWidth: number, maxHeight: number): Promise<MonochromeRaster> =>
  toMonochromeRaster(await loadGrayscaleImage(uri, maxWidth, maxHeight));

export const loadLogoRaster = (uri: string, layout: ReceiptLayout): Promise<MonochromeRaster> => {
  const box = logoBoxFor(layout);
  return loadRaster(uri, box.width, box.height);
};
