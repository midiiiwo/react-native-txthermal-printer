const { AndroidConfig, createRunOncePlugin, withAndroidManifest, withInfoPlist } = require('expo/config-plugins');

const pkg = require('./package.json');

const DEFAULT_BLUETOOTH_MESSAGE = 'Allow $(PRODUCT_NAME) to use Bluetooth to connect to receipt printers';
const DEFAULT_LOCAL_NETWORK_MESSAGE = 'Allow $(PRODUCT_NAME) to find receipt printers on your local network';

const ANDROID_PERMISSIONS = [
  { name: 'android.permission.BLUETOOTH', attributes: { 'android:maxSdkVersion': '30' } },
  { name: 'android.permission.BLUETOOTH_ADMIN', attributes: { 'android:maxSdkVersion': '30' } },
  { name: 'android.permission.ACCESS_FINE_LOCATION', attributes: { 'android:maxSdkVersion': '30' } },
  { name: 'android.permission.BLUETOOTH_SCAN', attributes: { 'android:usesPermissionFlags': 'neverForLocation' } },
  { name: 'android.permission.BLUETOOTH_CONNECT', attributes: {} },
  { name: 'android.permission.INTERNET', attributes: {} },
  { name: 'android.permission.ACCESS_WIFI_STATE', attributes: {} },
];

const ANDROID_FEATURES = ['android.hardware.bluetooth', 'android.hardware.bluetooth_le', 'android.hardware.usb.host'];

const resolveMessage = (option, existing, fallback) => {
  if (typeof option === 'string') return option;
  return existing || fallback;
};

const addIfMissing = (list, name, attributes) => {
  if (list.some(item => item.$['android:name'] === name)) return;
  list.push({ $: { 'android:name': name, ...attributes } });
};

const withPrinterInfoPlist = (config, { bluetoothPermission, localNetworkPermission }) =>
  withInfoPlist(config, mod => {
    if (bluetoothPermission !== false) {
      mod.modResults.NSBluetoothAlwaysUsageDescription = resolveMessage(
        bluetoothPermission,
        mod.modResults.NSBluetoothAlwaysUsageDescription,
        DEFAULT_BLUETOOTH_MESSAGE,
      );
    }
    if (localNetworkPermission !== false) {
      mod.modResults.NSLocalNetworkUsageDescription = resolveMessage(
        localNetworkPermission,
        mod.modResults.NSLocalNetworkUsageDescription,
        DEFAULT_LOCAL_NETWORK_MESSAGE,
      );
    }
    return mod;
  });

const withPrinterAndroidManifest = config =>
  withAndroidManifest(config, mod => {
    const manifest = AndroidConfig.Manifest.ensureToolsAvailable(mod.modResults).manifest;
    manifest['uses-permission'] = manifest['uses-permission'] || [];
    manifest['uses-feature'] = manifest['uses-feature'] || [];
    ANDROID_PERMISSIONS.forEach(({ name, attributes }) => addIfMissing(manifest['uses-permission'], name, attributes));
    ANDROID_FEATURES.forEach(name => addIfMissing(manifest['uses-feature'], name, { 'android:required': 'false' }));
    return mod;
  });

const withTxThermalPrinter = (config, options = {}) => {
  const withIos = withPrinterInfoPlist(config, options);
  if (options.androidPermissions === false) return withIos;
  return withPrinterAndroidManifest(withIos);
};

module.exports = createRunOncePlugin(withTxThermalPrinter, pkg.name, pkg.version);
