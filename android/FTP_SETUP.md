# Xbox FTP on Android

The Android app includes an FTP client for transferring files to an Xbox dashboard that exposes an FTP server.

## Current client behavior

- Connects to a host and control port entered in the Xbox FTP screen.
- Supports FTP login, directory listing, changing directories, creating and deleting folders, uploading, and downloading.
- Uses binary transfer mode and passive data connections.
- Prefers EPSV and falls back to PASV.
- For passive transfers, the client currently accepts data ports 50000–50010 and connects to the same host entered for the control connection. This avoids trying to connect to an unroutable guest-side PASV address behind NAT.

## Required server/network setup

1. Boot the Xbox guest or connect a physical Xbox to the same reachable network.
2. Enable the FTP server in the Xbox dashboard.
3. Configure the FTP server's passive data-port range to 50000–50010.
4. Make the FTP control port (default shown by the screen: 2121) and passive data ports reachable from the Android phone.
5. Enter the reachable host address, control port, username, and password in the app.

**Important:** The Android FTP screen is a client; it does not start an FTP server inside the Xbox guest. The current Android xemu NAT setup does not yet create the required SLIRP host-forward rules automatically. Therefore 127.0.0.1:2121 is only a placeholder for a future host-forward configuration, not proof that the guest FTP service is reachable. A real guest-to-host forwarding implementation and an end-to-end transfer test are still required before claiming integrated virtual-Xbox FTP support.

FTP sends credentials and data without encryption. Use it only on a trusted local network and avoid reusing important passwords.
