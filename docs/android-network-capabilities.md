# Android network capability boundaries

SADHIK JARVIS v1.9.48 adds an opt-in Android VpnService DNS firewall.

## What the app can do without root
- Ask Android for VpnService consent and establish a local TUN interface.
- Route only the synthetic resolver address 10.111.0.1/32 into that interface.
- Filter ordinary IPv4 UDP DNS questions against the user's domain blocklist.
- Relay permitted DNS questions to a user-selected IPv4 DNS resolver.
- Count total, allowed, blocked and failed DNS requests without retaining queried domains.
- Read the active network's interface, gateway, DNS servers and routes for diagnostics.
- Learn from explicit Correct/Wrong feedback with a tiny tabular Q-update. Learning is opt-in and suggestion-only.

## What it does not do
- It is not a full-device VPN/proxy and does not forward arbitrary TCP/UDP packets.
- It does not decrypt HTTPS/TLS, inspect message contents, or defeat certificate pinning.
- Apps using Private DNS, DNS-over-HTTPS, hard-coded resolvers, IPv6-only DNS paths, or their own encrypted DNS may bypass the DNS filter.
- The physical Android default gateway and system-wide routing table are not changed; only the app's VPN route to 10.111.0.1/32 is installed.
- AppOps cannot grant VPN permission or elevate an ordinary app to system/privileged status.
- eBPF/XDP kernel hooks and kernel-level packet policy require kernel capabilities/system integration that a normal third-party APK does not possess.
- Android does not provide an in-app Docker/container runtime or cluster orchestrator. A separate Linux host would be required for that.
- Reinforcement-learning feedback never edits or applies firewall rules automatically.

The service is started only after the user approves Android's VPN consent dialog. Stopping JARVIS or revoking the VPN permission removes the local tunnel.
