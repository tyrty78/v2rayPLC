// Minimal TrustTunnel SOCKS-only client executable for the v2rayPLC plugin.
//
// The upstream CLI (trusttunnel_client.cpp) cannot be compiled for Android as-is:
// it includes the Rust client-ffi (setup wizard / deep-link export) which the
// upstream CMake gates off on ANDROID. This main reuses only the public C++ API
// (vpnlibs_trusttunnel) and mirrors the CLI run_client() path minus wizard,
// deep-link export, Windows service, AutoNetworkMonitor and set_system_dns —
// the Android adapter (platform/android/lib/src/main/cpp/lib.cpp) likewise
// drives the client without those.
//
// SOCKS-only mode: the config carries [listener.socks] and no [listener.tun],
// so no TUN is created and no socket protection is required; the hosting app
// (v2rayPLC) excludes its own UID from the VPN, covering this child process.
#include <atomic>
#include <condition_variable>
#include <csignal>
#include <cstring>
#include <mutex>
#include <string>

#include <toml++/toml.h>

#include "common/logger.h"
#include "net/network_manager.h"
#include "net/tls.h"
#include "vpn/trusttunnel/client.h"
#include "vpn/trusttunnel/config.h"
#include "vpn/utils.h"

static ag::Logger g_logger("TT_SOCKS");
static std::atomic_bool keep_running{true};
static std::condition_variable g_waiter;
static std::mutex g_waiter_mutex;

static void stop_running() {
    keep_running = false;
    g_waiter.notify_all();
}

static void sighandler(int) {
    stop_running();
}

int main(int argc, char **argv) {
    signal(SIGPIPE, SIG_IGN);
    signal(SIGINT, sighandler);
    signal(SIGTERM, sighandler);

    std::string config_path;
    for (int i = 1; i < argc; ++i) {
        if (std::strcmp(argv[i], "--config") == 0 && i + 1 < argc) {
            config_path = argv[++i];
        }
    }
    if (config_path.empty()) {
        errlog(g_logger, "Usage: tt_socks --config <path/to/config.toml>");
        return 1;
    }

    toml::parse_result parse_result = toml::parse_file(config_path);
    if (!parse_result) {
        errlog(g_logger, "Failed parsing configuration: {}", parse_result.error().description());
        return 1;
    }
    std::optional config_res = ag::TrustTunnelConfig::build_config(parse_result.table());
    if (!config_res) {
        errlog(g_logger, "Failed to parse config");
        return 1;
    }
    auto &config = *config_res;
    ag::Logger::set_log_level(config.loglevel);
    ag::vpn_post_quantum_group_set_enabled(config.post_quantum_group_enabled);

    ag::VpnCallbacks callbacks = {
            .protect_handler = [](ag::SocketProtectEvent *) {
                // SOCKS-only: no TUN registered; hosting app UID is VPN-excluded.
            },
            .verify_handler =
                    [](ag::VpnVerifyCertificateEvent *event) {
                        const char *err = ag::tls_verify_cert(event->cert, event->chain, nullptr);
                        if (err == nullptr) {
                            event->result = 0;
                        } else {
                            errlog(g_logger, "Failed to verify certificate: {}", err);
                            event->result = -1;
                        }
                    },
            .state_changed_handler =
                    [](ag::VpnStateChangedEvent *event) {
                        switch (event->state) {
                        case ag::VPN_SS_DISCONNECTED:
                            if (event->error.code != 0) {
                                errlog(g_logger, "Disconnected with error: {} {}", event->error.code,
                                        ag::safe_to_string_view(event->error.text));
                                stop_running();
                            }
                            break;
                        case ag::VPN_SS_WAITING_RECOVERY:
                            infolog(g_logger, "Waiting recovery: to next={}ms error={} {}",
                                    event->waiting_recovery_info.time_to_next_ms,
                                    event->waiting_recovery_info.error.code,
                                    ag::safe_to_string_view(event->waiting_recovery_info.error.text));
                            break;
                        case ag::VPN_SS_CONNECTED:
                            infolog(g_logger, "Successfully connected to endpoint");
                            break;
                        default:
                            break;
                        }
                    },
            .connection_info_handler = [](ag::VpnConnectionInfoEvent *) {},
    };

    auto client = std::make_shared<ag::TrustTunnelClient>(std::move(config), std::move(callbacks));
    // fall_into_recovery=true: on an initial-connect failure enter the recovery loop instead of
    // exiting. The hosting core (v2rayPLC) stays "connected" while this process lives; exiting on
    // the first transient failure would leave Xray pointed at a dead SOCKS hop ("closed pipe")
    // until the user manually restarts. Post-connect failures always recover regardless.
    ag::TrustTunnelClient::ConnectOptions connect_options{};
    connect_options.fall_into_recovery = true;
    if (auto err = client->connect(ag::TrustTunnelClient::AutoSetup{}, connect_options)) {
        errlog(g_logger, "Failed to connect: {}", err->str());
        return 1;
    }

    std::unique_lock<std::mutex> lock(g_waiter_mutex);
    g_waiter.wait(lock, []() {
        return !keep_running.load();
    });

    client->disconnect();
    return 0;
}