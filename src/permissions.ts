import { PermissionsAndroid, Platform, type Permission } from 'react-native';

const ANDROID_12_API_LEVEL = 31;

const requiredAndroidPermissions = (): Permission[] =>
  Number(Platform.Version) >= ANDROID_12_API_LEVEL
    ? [PermissionsAndroid.PERMISSIONS.BLUETOOTH_SCAN, PermissionsAndroid.PERMISSIONS.BLUETOOTH_CONNECT]
    : [PermissionsAndroid.PERMISSIONS.ACCESS_FINE_LOCATION];

export const requestBluetoothPermissions = async (): Promise<boolean> => {
  if (Platform.OS !== 'android') return true;
  try {
    const results = await PermissionsAndroid.requestMultiple(requiredAndroidPermissions());
    return Object.values(results).every(result => result === PermissionsAndroid.RESULTS.GRANTED);
  } catch {
    return false;
  }
};
