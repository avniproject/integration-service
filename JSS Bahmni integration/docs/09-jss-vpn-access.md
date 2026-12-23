# JSS VPN Access — reaching JSS's Bahmni network from a Mac

How an Avni team member connects to JSS's network, where the production Bahmni and the planned integration machine sit ([08-uat-golive-checklist.md](08-uat-golive-checklist.md), item J3).

> **One shared profile.** JSS IT issued one VPN profile, `JSS_Prod_himesh`. The Avni team shares it. Use this profile; do not ask JSS for your own.

> **Where the files are.** The profile and its login are in the **Avni Bitwarden vault**, in the entry **JSS Bahmni Prerelease Integration Credentials**. Despite its name, it also holds the production VPN. Never copy them into this repo, a doc, a chat or Drive. This repo is public.

> **Only a person connects.** Do not run the VPN for an AI session or an automated job.

Apple Silicon Macs only: the paths assume Homebrew in `/opt/homebrew`.

---

## What the vault entry holds

| Attachment | What it is | Use it when |
|---|---|---|
| `himeshr-jss-vpn.zip` | A copy of the whole OpenVPN folder (`openvpn/`): profile, certificate, key, `openvpn.conf` and `credentials.txt` | **Normal setup.** Unzip and start |
| `JSS_Prod_himesh.zip` | The original profile as JSS IT sent it, with no login filled in | The copy is broken, or JSS IT has changed the profile |

## Set up (once per Mac)

1. Install OpenVPN: `brew install openvpn`.
2. Download `himeshr-jss-vpn.zip` from the vault entry. Check that its entries start with `openvpn/` and include `JSS_Prod_himesh.ovpn`: `unzip -l ~/Downloads/himeshr-jss-vpn.zip`.
3. Unzip it into Homebrew's config folder, so the files land in `/opt/homebrew/etc/openvpn/`:
   ```
   sudo unzip -o ~/Downloads/himeshr-jss-vpn.zip -d /opt/homebrew/etc/
   ```
4. From the repo root, fix the file owners and permissions (the login file must be readable by root only):
   ```
   make -C scripts/aws openvpn-setup
   ```
5. Delete the downloaded zip.

**Starting from the original zip instead:** put its `.ovpn`, `.p12` and `-tls.key` files in `/opt/homebrew/etc/openvpn/` and run `make -C scripts/aws openvpn-setup`. Then run `sudo nano /opt/homebrew/etc/openvpn/credentials.txt`, delete the two comment lines, and put the VPN username on line 1 and the password on line 2. Both are in the vault entry. Do not use `openvpn-edit-credentials`: it opens the file without `sudo` and cannot save it.

## First connection: run it in the foreground

This shows whether the profile and login work:

```
sudo /opt/homebrew/sbin/openvpn --cd /opt/homebrew/etc/openvpn --config openvpn.conf --verb 3
```

`Initialization Sequence Completed` means you are connected. `AUTH_FAILED` means the login is refused; ask JSS IT. Ctrl-C stops it. The `--cd` is needed because the config names its certificate and key without a folder.

Use the same command whenever the background service will not connect. The service writes no log, so `make -C scripts/aws openvpn-logs` will not show why.

## Day to day: the background service

| Step | Command |
|---|---|
| Connect | `make -C scripts/aws openvpn-start` |
| Check it is up | `make -C scripts/aws openvpn-status`, then look for a `utun` interface with an `inet` line (an IPv4 address). Ignore `utun` interfaces that show only `inet6 fe80…`; every Mac has those. The service line can say `none` while it runs |
| Disconnect | `make -C scripts/aws openvpn-stop` |

Once connected, open Bahmni in a browser. The vault entry's note has what is known about JSS's machines. If Bahmni's own address is not there yet, ask JSS IT for it (08, item J6) and add it to the note. Never write it in this repo.

**Stop the service after each use.** Once started, it reconnects every time the Mac restarts, until you stop it.

Starting the service makes some Homebrew openvpn folders owned by root, so a later `brew upgrade openvpn` needs `sudo`.

## When something changes

- **JSS IT changes the profile or password.** Update both attachments in the vault entry, then tell the team to redo the setup.
- **Someone leaves the Avni team.** Ask JSS IT to change the password, then update the vault entry.
- **Nothing connects.** Run the foreground command above and read what it prints.
