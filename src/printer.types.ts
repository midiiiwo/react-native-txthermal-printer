import type { NativeModule } from 'expo';

import type { GrayscaleImage, PrinterTransport } from './escpos/types';

export type ConnectionState = 'disconnected' | 'connecting' | 'connected';

export type BluetoothState = 'on' | 'off' | 'unauthorized' | 'unsupported';

export type PrinterErrorCode =
  | 'ERR_BLUETOOTH_OFF'
  | 'ERR_PERMISSION'
  | 'ERR_UNSUPPORTED'
  | 'ERR_NOT_FOUND'
  | 'ERR_NOT_CONNECTED'
  | 'ERR_CONNECT_TIMEOUT'
  | 'ERR_CONNECT'
  | 'ERR_WRITE'
  | 'ERR_WRITE_TIMEOUT'
  | 'ERR_NO_WRITE_CHARACTERISTIC'
  | 'ERR_INVALID_TARGET'
  | 'ERR_IMAGE';

export interface DiscoveredPrinter {
  id: string;
  name: string;
  transport: PrinterTransport;
  address: string;
  port?: number;
  isPaired: boolean;
  isConnected: boolean;
}

export interface PrinterTarget {
  transport: PrinterTransport;
  address: string;
  port?: number;
}

export interface ConnectionSnapshot {
  state: ConnectionState;
  address: string | null;
}

export interface ConnectionChangedPayload extends ConnectionSnapshot {
  error?: string;
}

export interface ScanFinishedPayload {
  error?: string;
}

export interface PrinterSubscription {
  remove: () => void;
}

export type ThermalPrinterEvents = {
  onPrinterFound: (printer: DiscoveredPrinter) => void;
  onScanFinished: (payload: ScanFinishedPayload) => void;
  onConnectionChanged: (payload: ConnectionChangedPayload) => void;
};

export declare class TxThermalPrinterNativeModule extends NativeModule<ThermalPrinterEvents> {
  getBluetoothState(): Promise<BluetoothState>;
  startBluetoothScan(timeoutMs: number): Promise<void>;
  stopBluetoothScan(): void;
  scanNetwork(port: number, timeoutMs: number): Promise<DiscoveredPrinter[]>;
  scanUsb(): Promise<DiscoveredPrinter[]>;
  connect(target: PrinterTarget): Promise<void>;
  write(data: Uint8Array): Promise<void>;
  disconnect(): Promise<void>;
  loadGrayscaleImage(uri: string, maxWidth: number, maxHeight: number): Promise<GrayscaleImage>;
  getConnectionState(): ConnectionSnapshot;
}
