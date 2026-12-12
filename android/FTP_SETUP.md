# Xbox FTP on Android

The Android app includes an FTP client for the Xbox dashboard FTP service.

## Virtual Xbox (Android xemu)

When the emulator uses the NAT backend, the Android launcher writes these SLIRP host-forward rules:

| Android loopback | Xbox guest | Purpose |
| --- | --- | --- |
| 127.0.0.1:2121 | 10.0.2.15:21 | FTP control |
| 127.0.0.1:50000–50010 | 10.0.2.15:50000–50010 | FTP passive data |

On Android, xemu binds these host-side forwards to 127.0.0.1 only. They are not exposed to other devices on Wi-Fi.

1. Enable **Network** in X1-BOX settings and use the NAT backend (System Link UDP mode uses a different backend).
2. Boot the Xbox guest and enable the FTP server in its dashboard.
3. Set the dashboard's passive FTP port range to **50000–50010**.
4. In the app's Xbox FTP screen, use host **127.0.0.1**, port **2121**, and the credentials configured in the dashboard.
5. Test listing first, then try a small upload/download.

The FTP screen is a client. It does not install or start a dashboard FTP server in the guest. FTP credentials and data are unencrypted, so keep the service enabled only when needed.

## Physical Xbox

For a physical Xbox, enter its reachable LAN address and the dashboard's FTP control port. Configure its passive range to 50000–50010 and ensure those ports are reachable from the phone. This physical-console path is separate from the virtual guest's loopback forwarding.

## Limitations / validation

The forwarding rules are configured in xemu's NAT network startup and the Android host side is loopback-only. End-to-end behavior still requires a running guest with a dashboard FTP server enabled and must be validated on-device; a successful APK build alone does not prove FTP transfers work.
