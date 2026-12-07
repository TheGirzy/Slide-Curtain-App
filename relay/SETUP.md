# Link Slide Local 0.3 to Google Home

This is a private, single-household Google Home **Cloud-to-cloud test integration**. A public HTTPS coordinator can run on a different network from the motor. Each participating Android phone initiates an outgoing connection. Motor IP addresses and Slide device codes stay on the phones. The coordinator receives names, stable motor IDs, availability and position. Direct app control works separately during an internet outage.

## 1. Prepare the coordinator

1. Sign in to the [Google Home Developer Console](https://console.home.google.com/) with the Google account that manages your Google Home. Create a project and copy its **project ID** (the machine-readable ID).
2. On your Linux server, install Node.js 22 or newer and copy `relay/server.mjs` to `/opt/slide-relay/server.mjs`. The process uses only built-in Node modules. The following example assumes Node is at `/usr/bin/node` and that Caddy already serves this machine.
3. Create a dedicated service account and generate private settings once. Substitute your project ID.

```sh
sudo useradd --system --home /var/lib/slide-relay --shell /usr/sbin/nologin slide-relay
sudo install -d -m 700 -o slide-relay -g slide-relay /var/lib/slide-relay
sudo -u slide-relay env SLIDE_CONFIG=/var/lib/slide-relay/slide-private.json /usr/bin/node /opt/slide-relay/server.mjs init YOUR_PROJECT_ID
```

Install the included `slide-relay.service` in `/etc/systemd/system/`, run `sudo systemctl daemon-reload` and `sudo systemctl enable --now slide-relay`. Verify with `systemctl status slide-relay`. Keep the private config and sibling state file across restarts. Inspect the config locally as the server administrator. It contains two different phone keys, an owner password, an OAuth client ID and a client secret.

4. Point a dedicated DNS hostname at your HTTPS ingress. Add this site block to Caddy using your actual hostname, validate the configuration and reload Caddy. Only the HTTPS site needs external access. The relay binds to loopback.

```caddyfile
slide.example.net {
    reverse_proxy 127.0.0.1:8788
}
```

## 2. Register the phones

Install 0.3 on each phone. On the curtain Wi-Fi, add the same motor in both apps and test its controls. Use the same inversion preference. In **Google Home relay**, enter the public HTTPS origin (example `https://slide.example.net`) and a different entry from `phoneKeys` on each phone. Tap **Start relay**, allow notifications, and check for **Connected · 1 reachable** before linking Google. Use **Stop relay** to opt out. After a phone reboot or force-stop, open the app and start the relay again.

## 3. Configure the Google integration

In the same Developer Console project create a **Cloud-to-cloud** integration. Name it **Slide Local**, choose **Curtain**, and upload a square app icon if prompted. Configure the following fields using your own HTTPS hostname.

| Setting | Value |
|---|---|
| OAuth client ID | `clientId` from private config |
| OAuth client secret | `clientSecret` from private config |
| Authorization URL | `https://slide.example.net/authorize` |
| Token URL | `https://slide.example.net/token` |
| Cloud fulfillment URL | `https://slide.example.net/home` |
| Client credentials placement | Request body (leave HTTP Basic authentication off) |

Save the integration and make it available for testing with your developer account. The allowed OAuth redirect is `https://oauth-redirect.googleusercontent.com/r/YOUR_PROJECT_ID`. A project ID mismatch causes linking to fail. The server answers SYNC, QUERY, EXECUTE and DISCONNECT. This personal test build answers state queries on demand. Proactive Home Graph Report State and commercial certification are outside this build.

## 4. In the Google Home app

1. Select the home containing your Nest speaker and use the developer project's Google account.
2. Tap **Add → Device → Link apps or services / Works with Google Home**. Menu labels vary by Google Home version.
3. Search for **[test] Slide Local**. Choose it and sign in using the generated **ownerPassword**. The phone relay key and your Google password are separate credentials.
4. Assign the discovered curtain to its room. Test a percentage from its tile, then say “Hey Google, open de gordijnen in de woonkamer tot 50 procent.” If you add another motor later, let its phone report it, then ask Google to sync your devices.
5. Turn off Wi-Fi on phone A and repeat using the Nest speaker while phone B remains connected. Switch off both relays and check the offline state after about 12 seconds. A previously claimed command that loses its acknowledgement expires to avoid sending it twice. Issue a new command after failover.

If the test service is absent, verify the Google account, saved draft and test access. If linking succeeds but no curtain appears, verify at least one reachable motor in Slide Local before resyncing. A phone in deep sleep or under aggressive battery restrictions can miss commands. Confirm behavior on your own phones with their screens locked.

[Google integration testing](https://developers.home.google.com/cloud-to-cloud/test) · [Google account linking](https://developers.home.google.com/cloud-to-cloud/project/authorization)
