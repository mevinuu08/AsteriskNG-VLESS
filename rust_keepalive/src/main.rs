// Copyright 2026, AsteriskNG contributors
// SPDX-License-Identifier: GPL-3.0

use rustls::{ClientConfig, ClientConnection, RootCertStore, StreamOwned};
use std::collections::VecDeque;
use std::env;
use std::ffi::CString;
use std::fs;
use std::io::{self, Read, Write};
use std::net::{IpAddr, Ipv4Addr, SocketAddr, TcpStream, ToSocketAddrs, UdpSocket};
use std::os::unix::io::AsRawFd;
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicI32, Ordering};
use std::sync::{Arc, OnceLock, RwLock};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

const BROWSER_UA: &str = "Mozilla/5.0 (Linux; Android 14; SM-G981B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
const OOKLA_JSON_API: &str = "https://www.speedtest.net/api/js/servers?engine=js&limit=8";
const OOKLA_XML_API: &str = "https://www.speedtest.net/speedtest-servers-static.php";
const FAST_COM_API: &str =
    "https://api.fast.com/netflix/speedtest/v2?https=true&token=YXNkZmFzZGxmbnNkYWZoYXNkZmhrYWxm&urlCount=3";
const RESOLVE_TTL_SECS: u64 = 6 * 60 * 60;
const MAX_RECENT_LOGS: usize = 4;
const MAX_LOG_LEN: usize = 120;
const MAX_REDIRECTS: usize = 4;
const MAX_HEADER_BYTES: usize = 32 * 1024;
const MAX_TEXT_BODY_BYTES: usize = 512 * 1024;

const ANDROID_FWMARK_PROTECTED_FROM_VPN: libc::c_int = 0x0002_0000;
const MAX_CONNECT_CANDIDATES: usize = 3;
const MAX_ADDRS_PER_CANDIDATE: usize = 2;
const SCREEN_OFF_INTERVAL_SEC: u64 = 300;
const HEAD_PULSE_MAX_BYTES: usize = 1024;
const MAX_EXCHANGE_DURATION: Duration = Duration::from_secs(20);
const DNS_TYPE_A: u16 = 1;
const DNS_TYPE_AAAA: u16 = 28;

static STOP_FLAG: AtomicBool = AtomicBool::new(false);
static WAKE_WRITE_FD: AtomicI32 = AtomicI32::new(-1);
static CELL_DNS_SERVERS: OnceLock<RwLock<Vec<IpAddr>>> = OnceLock::new();
static DOH_TLS_CONFIG: OnceLock<Arc<ClientConfig>> = OnceLock::new();

fn set_runtime_dns_servers(servers: &[IpAddr]) {
    let lock = CELL_DNS_SERVERS.get_or_init(|| RwLock::new(Vec::new()));
    if let Ok(mut guard) = lock.write() {
        guard.clear();
        guard.extend(servers.iter().copied());
    }
}

fn get_runtime_dns_servers() -> Vec<IpAddr> {
    CELL_DNS_SERVERS
        .get()
        .and_then(|lock| lock.read().ok().map(|g| g.clone()))
        .unwrap_or_default()
}

fn set_runtime_tls_config(tls: &Arc<ClientConfig>) {
    let _ = DOH_TLS_CONFIG.set(Arc::clone(tls));
}

extern "C" fn handle_signal(_sig: libc::c_int) {
    STOP_FLAG.store(true, Ordering::SeqCst);
    let fd = WAKE_WRITE_FD.load(Ordering::Relaxed);
    if fd >= 0 {
        let byte: u8 = 1;
        unsafe {
            let _ = libc::write(fd, &byte as *const u8 as *const libc::c_void, 1);
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
struct CellCandidate {
    name: String,
    has_ipv4: bool,
    has_global_ipv6: bool,
    is_default_route: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
struct Config {
    enabled: bool,
    mode: u8, // 0=AutoBest, 1=SpeedtestBest, 2=FastCom, 3=Custom
    pulse_bytes: usize,
    custom_target: String,
    interval_sec: u64,
    cellular_only: bool,
    screen_off_backoff: bool,
    screen_interactive: bool,
    pulse_nonce: u64,
    dns_servers: Vec<IpAddr>,
}

impl Default for Config {
    fn default() -> Self {
        Self {
            enabled: true,
            mode: 0,
            pulse_bytes: 1024,
            custom_target: String::new(),
            interval_sec: 60,
            cellular_only: true,
            screen_off_backoff: true,
            screen_interactive: true,
            pulse_nonce: 0,
            dns_servers: Vec::new(),
        }
    }
}

#[derive(Clone, Debug, PartialEq, Eq)]
struct Endpoint {
    url: String,
    display_host: String,
    source: &'static str,
}

#[derive(Clone, Debug)]
struct ParsedUrl {
    scheme: String,
    host: String,
    port: u16,
    path_and_query: String,
}

#[derive(Clone, Debug)]
struct HttpResult {
    status_code: u16,
    location: Option<String>,
    body: Vec<u8>,
    ttfb_ms: u64,
    total_ms: u64,
}

#[derive(Clone, Debug)]
struct StatusSnapshot {
    running: bool,
    active_host: String,
    active_url: String,
    latency_ms: i64,
    speed_mbps: f64,
    bytes: u64,
    http_code: u16,
    method: String,
    network: String,
    waiting_cellular: bool,
    iface: String,
    ping_count: u64,
    last_success_ms: u64,
    error: String,
    recent_log: VecDeque<String>,
}

impl StatusSnapshot {
    fn new() -> Self {
        Self {
            running: true,
            active_host: String::new(),
            active_url: String::new(),
            latency_ms: -1,
            speed_mbps: -1.0,
            bytes: 0,
            http_code: 0,
            method: String::from("Rust Daemon"),
            network: String::from("Starting"),
            waiting_cellular: false,
            iface: String::new(),
            ping_count: 0,
            last_success_ms: 0,
            error: String::new(),
            recent_log: VecDeque::with_capacity(MAX_RECENT_LOGS),
        }
    }

    fn push_log(&mut self, msg: String) {
        let clipped: String = msg.chars().take(MAX_LOG_LEN).collect();
        if self.recent_log.len() >= MAX_RECENT_LOGS {
            self.recent_log.pop_front();
        }
        self.recent_log.push_back(clipped);
    }

    fn to_json(&self) -> String {
        let pid = std::process::id();
        let joined_log = self
            .recent_log
            .iter()
            .cloned()
            .collect::<Vec<_>>()
            .join("\n");
        let speed_str = if self.speed_mbps > 0.0 {
            format!("{:.2}", self.speed_mbps)
        } else {
            String::from("-1.0")
        };
        format!(
            "{{\"running\":{},\"host\":\"{}\",\"url\":\"{}\",\"latency_ms\":{},\"speed_mbps\":{},\"bytes\":{},\"http_code\":{},\"method\":\"{}\",\"network\":\"{}\",\"waiting_cellular\":{},\"iface\":\"{}\",\"ping_count\":{},\"last_success_ms\":{},\"error\":\"{}\",\"recent_log\":\"{}\",\"pid\":{}}}",
            self.running,
            json_escape(&self.active_host),
            json_escape(&self.active_url),
            self.latency_ms,
            speed_str,
            self.bytes,
            self.http_code,
            json_escape(&self.method),
            json_escape(&self.network),
            self.waiting_cellular,
            json_escape(&self.iface),
            self.ping_count,
            self.last_success_ms,
            json_escape(&self.error),
            json_escape(&joined_log),
            pid
        )
    }
}

fn json_escape(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for ch in s.chars() {
        match ch {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            '\t' => out.push_str("\\t"),
            c if (c as u32) < 0x20 => {}
            c => out.push(c),
        }
    }
    out
}

fn epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

fn epoch_nanos() -> u128 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_nanos())
        .unwrap_or(0)
}

fn parse_config_str(content: &str) -> Config {
    let mut cfg = Config::default();
    for line in content.lines() {
        let trimmed = line.trim();
        if trimmed.is_empty() || trimmed.starts_with('#') {
            continue;
        }
        let Some((k, v)) = trimmed.split_once('=') else {
            continue;
        };
        let key = k.trim();
        let val = v.trim();
        match key {
            "enabled" => cfg.enabled = val == "1" || val.eq_ignore_ascii_case("true"),
            "mode" => {
                if let Ok(m) = val.parse::<u8>() {
                    cfg.mode = m.min(3);
                }
            }
            "pulse_bytes" => {
                if let Ok(b) = val.parse::<usize>() {
                    cfg.pulse_bytes = b.clamp(256, 512 * 1024);
                }
            }
            "custom_target" => cfg.custom_target = val.to_string(),
            "interval_sec" => {
                if let Ok(s) = val.parse::<u64>() {
                    cfg.interval_sec = s.clamp(3, 600);
                }
            }
            "cellular_only" => cfg.cellular_only = val == "1" || val.eq_ignore_ascii_case("true"),
            "screen_off_backoff" => {
                cfg.screen_off_backoff = val == "1" || val.eq_ignore_ascii_case("true")
            }
            "screen_interactive" => {
                cfg.screen_interactive = val == "1" || val.eq_ignore_ascii_case("true")
            }
            "pulse_nonce" => {
                if let Ok(n) = val.parse::<u64>() {
                    cfg.pulse_nonce = n;
                }
            }
            "dns_servers" => {
                cfg.dns_servers = val
                    .split(',')
                    .filter_map(|part| part.trim().parse::<IpAddr>().ok())
                    .filter(|ip| !is_sinkhole_ip(ip))
                    .take(4)
                    .collect();
            }
            _ => {}
        }
    }
    cfg
}

fn load_config(path: &str) -> Option<Config> {
    let content = fs::read_to_string(path).ok()?;
    Some(parse_config_str(&content))
}

fn write_atomic(path: &str, content: &str) {
    if path.is_empty() {
        return;
    }
    let tmp = format!("{}.tmp", path);
    if let Some(parent) = Path::new(path).parent() {
        let _ = fs::create_dir_all(parent);
    }
    // Runs as root inside an app-writable directory: never follow a pre-created symlink.
    let _ = fs::remove_file(&tmp);
    if let Ok(mut f) = fs::OpenOptions::new().write(true).create_new(true).open(&tmp) {
        if f.write_all(content.as_bytes()).is_ok() {
            let _ = f.flush();
            if let Ok(c_tmp) = CString::new(tmp.as_str()) {
                unsafe {
                    libc::chmod(c_tmp.as_ptr(), 0o644);
                }
            }
            let _ = fs::rename(&tmp, path);
        }
    }
}

fn parse_url(raw: &str) -> Option<ParsedUrl> {
    let trimmed = raw.trim();
    let has_prefix = |prefix: &str| {
        trimmed
            .get(..prefix.len())
            .map_or(false, |head| head.eq_ignore_ascii_case(prefix))
    };
    let (scheme, rest) = if has_prefix("https://") {
        ("https", &trimmed[8..])
    } else if has_prefix("http://") {
        ("http", &trimmed[7..])
    } else {
        return None;
    };

    let (authority, path_and_query) = match rest.find('/') {
        Some(idx) => (&rest[..idx], &rest[idx..]),
        None => (rest, "/"),
    };
    let authority = authority.split('?').next()?.split('#').next()?;
    let authority = authority.rsplit('@').next()?;
    if authority.is_empty() {
        return None;
    }

    let default_port = if scheme == "https" { 443 } else { 80 };
    let (host, port) = if authority.starts_with('[') {
        let close = authority.find(']')?;
        let h = &authority[1..close];
        let after = &authority[close + 1..];
        let p = if let Some(ps) = after.strip_prefix(':') {
            ps.parse::<u16>().ok()?
        } else {
            default_port
        };
        (h.to_string(), p)
    } else if let Some((h, ps)) = authority.rsplit_once(':') {
        if ps.chars().all(|c| c.is_ascii_digit()) && !ps.is_empty() {
            (h.to_string(), ps.parse::<u16>().ok()?)
        } else {
            (authority.to_string(), default_port)
        }
    } else {
        (authority.to_string(), default_port)
    };

    if host.is_empty() || host.contains(char::is_whitespace) {
        return None;
    }

    Some(ParsedUrl {
        scheme: scheme.to_string(),
        host,
        port,
        path_and_query: path_and_query.to_string(),
    })
}

fn append_cache_buster(url: &str, nonce: u128) -> String {
    if url.contains('?') {
        format!("{}&r={}", url, nonce)
    } else {
        format!("{}?r={}", url, nonce)
    }
}

fn host_header(parsed: &ParsedUrl) -> String {
    let is_default = (parsed.scheme == "https" && parsed.port == 443)
        || (parsed.scheme == "http" && parsed.port == 80);
    if is_default {
        parsed.host.clone()
    } else {
        format!("{}:{}", parsed.host, parsed.port)
    }
}

fn is_cellular_iface_name(name: &str) -> bool {
    name.starts_with("v4-rmnet")
        || name.starts_with("rmnet_data")
        || name.starts_with("rmnet")
        || name.starts_with("ccmni")
        || name.starts_with("pdp_ip")
        || name.starts_with("wwan")
}

fn is_usable_ipv4(octets: [u8; 4]) -> bool {
    // Reject unspecified, loopback, and link-local (169.254.x.x).
    octets[0] != 0 && octets[0] != 127 && !(octets[0] == 169 && octets[1] == 254)
}

fn is_global_ipv6(octets: [u8; 16]) -> bool {
    // Reject ::, ::1, and link-local fe80::/10.
    if octets.iter().all(|&b| b == 0) {
        return false;
    }
    if octets[..15].iter().all(|&b| b == 0) && octets[15] == 1 {
        return false;
    }
    !(octets[0] == 0xfe && (octets[1] & 0xc0) == 0x80)
}

fn parse_default_route_ifaces(route_table: &str) -> Vec<String> {
    let mut result = Vec::new();
    for line in route_table.lines().skip(1) {
        let cols: Vec<&str> = line.split_whitespace().collect();
        if cols.len() < 4 {
            continue;
        }
        let iface = cols[0];
        let dest = cols[1];
        let flags = u32::from_str_radix(cols[3], 16).unwrap_or(0);
        // RTF_UP = 0x1
        if dest == "00000000" && (flags & 0x1) != 0 && is_cellular_iface_name(iface) {
            if !result.iter().any(|x| x == iface) {
                result.push(iface.to_string());
            }
        }
    }
    result
}

fn cell_candidate_rank(c: &CellCandidate) -> u8 {
    let base = if c.name.starts_with("v4-rmnet") {
        0
    } else if c.name.starts_with("rmnet_data") {
        1
    } else if c.name.starts_with("rmnet") {
        2
    } else if c.name.starts_with("ccmni") {
        3
    } else {
        4
    };
    let route_bonus = if c.is_default_route { 0 } else { 20 };
    let family_bonus = if c.has_ipv4 { 0 } else { 10 };
    route_bonus + family_bonus + base
}

fn detect_cellular_candidates() -> (Vec<CellCandidate>, bool) {
    let mut wifi_up = false;
    let default_routes = fs::read_to_string("/proc/net/route")
        .map(|s| parse_default_route_ifaces(&s))
        .unwrap_or_default();

    let (ipv4_ifaces, ipv6_ifaces) = collect_active_global_ifaces();
    let entries = match fs::read_dir("/sys/class/net") {
        Ok(e) => e,
        Err(_) => return (Vec::new(), false),
    };

    let mut candidates = Vec::new();
    for entry in entries.flatten() {
        let name = entry.file_name().to_string_lossy().to_string();
        let has_ipv4 = ipv4_ifaces.iter().any(|n| n == &name);
        let has_global_ipv6 = ipv6_ifaces.iter().any(|n| n == &name);
        if !has_ipv4 && !has_global_ipv6 {
            continue;
        }
        let oper = fs::read_to_string(format!("/sys/class/net/{}/operstate", name))
            .unwrap_or_default()
            .trim()
            .to_lowercase();
        if oper == "down" {
            continue;
        }

        if name.starts_with("wlan") {
            wifi_up = true;
            continue;
        }
        if !is_cellular_iface_name(&name) {
            continue;
        }
        candidates.push(CellCandidate {
            is_default_route: default_routes.iter().any(|r| r == &name),
            name,
            has_ipv4,
            has_global_ipv6,
        });
    }

    candidates.sort_by(|a, b| {
        cell_candidate_rank(a)
            .cmp(&cell_candidate_rank(b))
            .then_with(|| a.name.cmp(&b.name))
    });
    (candidates, wifi_up)
}

fn collect_active_global_ifaces() -> (Vec<String>, Vec<String>) {
    let mut ipv4_ifaces = Vec::new();
    let mut ipv6_ifaces = Vec::new();
    unsafe {
        let mut ifap: *mut libc::ifaddrs = std::ptr::null_mut();
        if libc::getifaddrs(&mut ifap) == 0 && !ifap.is_null() {
            let mut cur = ifap;
            while !cur.is_null() {
                let ifa = &*cur;
                if !ifa.ifa_name.is_null()
                    && !ifa.ifa_addr.is_null()
                    && (ifa.ifa_flags & (libc::IFF_UP as u32)) != 0
                    && (ifa.ifa_flags & (libc::IFF_LOOPBACK as u32)) == 0
                {
                    let cstr = std::ffi::CStr::from_ptr(ifa.ifa_name);
                    if let Ok(name) = cstr.to_str() {
                        let sa_family = (*ifa.ifa_addr).sa_family as i32;
                        if sa_family == libc::AF_INET {
                            let sin = &*(ifa.ifa_addr as *const libc::sockaddr_in);
                            let octets = sin.sin_addr.s_addr.to_ne_bytes();
                            if is_usable_ipv4(octets)
                                && !ipv4_ifaces.iter().any(|x: &String| x == name)
                            {
                                ipv4_ifaces.push(name.to_string());
                            }
                        } else if sa_family == libc::AF_INET6 {
                            let sin6 = &*(ifa.ifa_addr as *const libc::sockaddr_in6);
                            if is_global_ipv6(sin6.sin6_addr.s6_addr)
                                && !ipv6_ifaces.iter().any(|x: &String| x == name)
                            {
                                ipv6_ifaces.push(name.to_string());
                            }
                        }
                    }
                }
                cur = ifa.ifa_next;
            }
            libc::freeifaddrs(ifap);
        }
    }
    (ipv4_ifaces, ipv6_ifaces)
}

fn is_sinkhole_ip(ip: &IpAddr) -> bool {
    match ip {
        IpAddr::V4(v4) => v4.is_unspecified() || v4.is_loopback(),
        IpAddr::V6(v6) => {
            if v6.is_unspecified() || v6.is_loopback() {
                return true;
            }
            if let Some(mapped) = v6.to_ipv4_mapped() {
                return mapped.is_unspecified() || mapped.is_loopback();
            }
            false
        }
    }
}

fn filter_non_sinkhole_addrs(addrs: Vec<SocketAddr>) -> Vec<SocketAddr> {
    let mut unique = Vec::new();
    for addr in addrs {
        if !is_sinkhole_ip(&addr.ip()) && !unique.contains(&addr) {
            unique.push(addr);
        }
    }
    unique
}

fn encode_dns_query(host: &str, qtype: u16, tx_id: u16) -> Option<Vec<u8>> {
    let trimmed = host.trim().trim_end_matches('.');
    if trimmed.is_empty() || trimmed.len() > 253 {
        return None;
    }
    let mut pkt = Vec::with_capacity(trimmed.len() + 18);
    pkt.extend_from_slice(&tx_id.to_be_bytes());
    pkt.extend_from_slice(&0x0100u16.to_be_bytes()); // RD=1 standard query
    pkt.extend_from_slice(&1u16.to_be_bytes()); // QDCOUNT=1
    pkt.extend_from_slice(&0u16.to_be_bytes()); // ANCOUNT
    pkt.extend_from_slice(&0u16.to_be_bytes()); // NSCOUNT
    pkt.extend_from_slice(&0u16.to_be_bytes()); // ARCOUNT
    for label in trimmed.split('.') {
        let len = label.len();
        if len == 0 || len > 63 || !label.is_ascii() {
            return None;
        }
        pkt.push(len as u8);
        pkt.extend_from_slice(label.as_bytes());
    }
    pkt.push(0); // root label terminator
    pkt.extend_from_slice(&qtype.to_be_bytes());
    pkt.extend_from_slice(&1u16.to_be_bytes()); // QCLASS=IN
    Some(pkt)
}

fn skip_dns_name(buf: &[u8], mut offset: usize) -> Option<usize> {
    let mut steps = 0usize;
    while offset < buf.len() && steps < 128 {
        steps += 1;
        let len = buf[offset];
        if len == 0 {
            return Some(offset + 1);
        }
        if (len & 0xC0) == 0xC0 {
            // Compression pointer consumes 2 bytes in place and terminates name.
            return if offset + 1 < buf.len() {
                Some(offset + 2)
            } else {
                None
            };
        }
        let step = (len as usize) + 1;
        offset = offset.checked_add(step)?;
    }
    None
}

fn parse_dns_response(buf: &[u8], expected_tx_id: u16, port: u16) -> Vec<SocketAddr> {
    if buf.len() < 12 {
        return Vec::new();
    }
    let tx_id = u16::from_be_bytes([buf[0], buf[1]]);
    let flags = u16::from_be_bytes([buf[2], buf[3]]);
    if tx_id != expected_tx_id || (flags & 0x8000) == 0 || (flags & 0x000F) != 0 {
        return Vec::new();
    }
    let qdcount = u16::from_be_bytes([buf[4], buf[5]]) as usize;
    let ancount = u16::from_be_bytes([buf[6], buf[7]]) as usize;
    let mut offset = 12usize;

    for _ in 0..qdcount.min(8) {
        let Some(next) = skip_dns_name(buf, offset) else {
            return Vec::new();
        };
        offset = match next.checked_add(4) {
            Some(v) if v <= buf.len() => v,
            _ => return Vec::new(),
        };
    }

    let mut out = Vec::new();
    for _ in 0..ancount.min(32) {
        let Some(next) = skip_dns_name(buf, offset) else {
            break;
        };
        offset = next;
        if offset + 10 > buf.len() {
            break;
        }
        let rtype = u16::from_be_bytes([buf[offset], buf[offset + 1]]);
        let rclass = u16::from_be_bytes([buf[offset + 2], buf[offset + 3]]);
        let rdlen = u16::from_be_bytes([buf[offset + 8], buf[offset + 9]]) as usize;
        offset += 10;
        if offset + rdlen > buf.len() {
            break;
        }
        if rclass == 1 {
            if rtype == DNS_TYPE_A && rdlen == 4 {
                let ip = IpAddr::V4(Ipv4Addr::new(
                    buf[offset],
                    buf[offset + 1],
                    buf[offset + 2],
                    buf[offset + 3],
                ));
                if !is_sinkhole_ip(&ip) {
                    let sa = SocketAddr::new(ip, port);
                    if !out.contains(&sa) {
                        out.push(sa);
                    }
                }
            } else if rtype == DNS_TYPE_AAAA && rdlen == 16 {
                let mut octets = [0u8; 16];
                octets.copy_from_slice(&buf[offset..offset + 16]);
                let ip = IpAddr::V6(std::net::Ipv6Addr::from(octets));
                if !is_sinkhole_ip(&ip) {
                    let sa = SocketAddr::new(ip, port);
                    if !out.contains(&sa) {
                        out.push(sa);
                    }
                }
            }
        }
        offset += rdlen;
    }
    out
}

fn send_udp_dns_query(
    server: IpAddr,
    query: &[u8],
    tx_id: u16,
    port: u16,
    bind_iface: Option<&str>,
    protect_from_vpn: bool,
    timeout: Duration,
) -> Vec<SocketAddr> {
    let domain = match server {
        IpAddr::V4(_) => libc::AF_INET,
        IpAddr::V6(_) => libc::AF_INET6,
    };
    let fd = unsafe { libc::socket(domain, libc::SOCK_DGRAM, 0) };
    if fd < 0 {
        return Vec::new();
    }
    if let Some(iface) = bind_iface {
        if !iface.is_empty() {
            if let Ok(c_iface) = CString::new(iface) {
                unsafe {
                    libc::setsockopt(
                        fd,
                        libc::SOL_SOCKET,
                        libc::SO_BINDTODEVICE,
                        c_iface.as_ptr() as *const libc::c_void,
                        (iface.len() + 1) as libc::socklen_t,
                    );
                }
            }
        }
    }
    if protect_from_vpn {
        let mark = ANDROID_FWMARK_PROTECTED_FROM_VPN;
        unsafe {
            libc::setsockopt(
                fd,
                libc::SOL_SOCKET,
                libc::SO_MARK,
                &mark as *const _ as *const libc::c_void,
                std::mem::size_of::<libc::c_int>() as libc::socklen_t,
            );
        }
    }
    let sock = unsafe {
        use std::os::unix::io::FromRawFd;
        UdpSocket::from_raw_fd(fd)
    };
    let _ = sock.set_read_timeout(Some(timeout));
    let _ = sock.set_write_timeout(Some(timeout));
    if sock.connect(SocketAddr::new(server, 53)).is_err() {
        return Vec::new();
    }
    if sock.send(query).is_err() {
        return Vec::new();
    }
    let mut buf = [0u8; 1500];
    match sock.recv(&mut buf) {
        Ok(n) if n >= 12 => parse_dns_response(&buf[..n], tx_id, port),
        _ => Vec::new(),
    }
}

fn resolve_via_direct_udp_dns(
    host: &str,
    port: u16,
    dns_servers: &[IpAddr],
    candidates: &[CellCandidate],
) -> Vec<SocketAddr> {
    let mut servers = Vec::with_capacity(6);
    for &s in dns_servers {
        if !is_sinkhole_ip(&s) && !servers.contains(&s) {
            servers.push(s);
        }
    }
    for fallback in [
        IpAddr::V4(Ipv4Addr::new(1, 1, 1, 1)),
        IpAddr::V4(Ipv4Addr::new(8, 8, 8, 8)),
        IpAddr::V4(Ipv4Addr::new(9, 9, 9, 9)),
    ] {
        if !servers.contains(&fallback) {
            servers.push(fallback);
        }
    }
    servers.truncate(5);

    let seed = (epoch_nanos() & 0xFFFF) as u16;
    let timeout = Duration::from_millis(1800);
    for (q_idx, qtype) in [DNS_TYPE_A, DNS_TYPE_AAAA].into_iter().enumerate() {
        let tx_id = seed.wrapping_add((q_idx as u16) * 17 + 1);
        let Some(query) = encode_dns_query(host, qtype, tx_id) else {
            return Vec::new();
        };
        for server in &servers {
            for cand in candidates.iter().take(2) {
                let res = send_udp_dns_query(
                    *server,
                    &query,
                    tx_id,
                    port,
                    Some(&cand.name),
                    true,
                    timeout,
                );
                if !res.is_empty() {
                    return res;
                }
            }
            let res = send_udp_dns_query(*server, &query, tx_id, port, None, false, timeout);
            if !res.is_empty() {
                return res;
            }
        }
    }
    Vec::new()
}

fn parse_doh_json_ips(json: &str, port: u16) -> Vec<SocketAddr> {
    let mut out = Vec::new();
    let needle = "\"data\"";
    let mut rest = json;
    while let Some(pos) = rest.find(needle) {
        let after_key = &rest[pos + needle.len()..];
        let Some(colon) = after_key.find(':') else {
            break;
        };
        let after_colon = after_key[colon + 1..].trim_start();
        let Some(stripped) = after_colon.strip_prefix('"') else {
            rest = &after_key[colon + 1..];
            continue;
        };
        let Some(end_q) = stripped.find('"') else {
            break;
        };
        let val = &stripped[..end_q];
        if let Ok(ip) = val.parse::<IpAddr>() {
            if !is_sinkhole_ip(&ip) {
                let sa = SocketAddr::new(ip, port);
                if !out.contains(&sa) {
                    out.push(sa);
                }
            }
        }
        rest = &stripped[end_q + 1..];
    }
    out
}

fn resolve_via_doh(
    host: &str,
    port: u16,
    candidates: &[CellCandidate],
    tls_config: &Arc<ClientConfig>,
) -> Vec<SocketAddr> {
    if !host
        .bytes()
        .all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'-')
    {
        return Vec::new();
    }
    let providers = [
        (
            IpAddr::V4(Ipv4Addr::new(1, 1, 1, 1)),
            "cloudflare-dns.com",
            format!("/dns-query?name={}&type=A", host),
        ),
        (
            IpAddr::V4(Ipv4Addr::new(8, 8, 8, 8)),
            "dns.google",
            format!("/resolve?name={}&type=A", host),
        ),
    ];
    let timeout = Duration::from_secs(3);
    for (ip, sni, path) in providers {
        let addr = SocketAddr::new(ip, 443);
        let tcp_opt = candidates
            .iter()
            .take(2)
            .find_map(|c| connect_single_tcp(addr, Some(&c.name), true, timeout).ok())
            .or_else(|| connect_single_tcp(addr, None, false, timeout).ok());
        let Some(tcp) = tcp_opt else {
            continue;
        };
        let Ok(server_name) = rustls::pki_types::ServerName::try_from(sni.to_string()) else {
            continue;
        };
        let Ok(conn) = ClientConnection::new(Arc::clone(tls_config), server_name) else {
            continue;
        };
        let req = format!(
            "GET {} HTTP/1.1\r\nHost: {}\r\nAccept: application/dns-json\r\nConnection: close\r\n\r\n",
            path, sni
        );
        let mut stream = StreamOwned::new(conn, tcp);
        if let Ok(res) = perform_http_exchange(&mut stream, req.as_bytes(), 16 * 1024, Instant::now())
        {
            if (200..=299).contains(&res.status_code) {
                let body = String::from_utf8_lossy(&res.body);
                let addrs = parse_doh_json_ips(&body, port);
                if !addrs.is_empty() {
                    return addrs;
                }
            }
        }
    }
    Vec::new()
}

fn resolve_target_addrs(
    host: &str,
    port: u16,
    candidates: &[CellCandidate],
) -> io::Result<Vec<SocketAddr>> {
    if let Ok(ip) = host.parse::<IpAddr>() {
        if is_sinkhole_ip(&ip) {
            return Err(io::Error::new(
                io::ErrorKind::AddrNotAvailable,
                format!("sinkhole IP ({})", host),
            ));
        }
        return Ok(vec![SocketAddr::new(ip, port)]);
    }

    let system_err = match (host, port).to_socket_addrs() {
        Ok(addrs) => {
            let clean = filter_non_sinkhole_addrs(addrs.collect());
            if !clean.is_empty() {
                return Ok(clean);
            }
            String::from("sinkholed by /etc/hosts")
        }
        Err(e) => e.to_string(),
    };

    // Bypass Re-Malwack / AdAway / bindhosts (/system/etc/hosts -> 0.0.0.0 / 127.0.0.1 / ::)
    // using direct carrier/public UDP DNS bound to cellular, then literal-IP DoH fallback.
    let dns_servers = get_runtime_dns_servers();
    let direct = resolve_via_direct_udp_dns(host, port, &dns_servers, candidates);
    if !direct.is_empty() {
        return Ok(direct);
    }
    if let Some(tls) = DOH_TLS_CONFIG.get() {
        let doh = resolve_via_doh(host, port, candidates, tls);
        if !doh.is_empty() {
            return Ok(doh);
        }
    }

    Err(io::Error::new(
        io::ErrorKind::NotFound,
        format!("DNS error ({}): {}", host, system_err),
    ))
}

fn pick_addrs_for_family(addrs: &[SocketAddr], prefer_ipv4: bool) -> Vec<SocketAddr> {
    let mut ordered: Vec<SocketAddr> = addrs
        .iter()
        .copied()
        .filter(|a| a.is_ipv4() == prefer_ipv4)
        .collect();
    ordered.extend(
        addrs
            .iter()
            .copied()
            .filter(|a| a.is_ipv4() != prefer_ipv4),
    );
    ordered.truncate(MAX_ADDRS_PER_CANDIDATE);
    ordered
}

fn connect_single_tcp(
    addr: SocketAddr,
    bind_iface: Option<&str>,
    protect_from_vpn: bool,
    timeout: Duration,
) -> io::Result<TcpStream> {
    let domain = match addr {
        SocketAddr::V4(_) => libc::AF_INET,
        SocketAddr::V6(_) => libc::AF_INET6,
    };

    let fd = unsafe { libc::socket(domain, libc::SOCK_STREAM, 0) };
    if fd < 0 {
        return Err(io::Error::last_os_error());
    }

    let setup = || -> io::Result<()> {
        if let Some(iface) = bind_iface {
            if !iface.is_empty() {
                let c_iface = CString::new(iface)
                    .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "bad iface"))?;
                let rc = unsafe {
                    libc::setsockopt(
                        fd,
                        libc::SOL_SOCKET,
                        libc::SO_BINDTODEVICE,
                        c_iface.as_ptr() as *const libc::c_void,
                        (iface.len() + 1) as libc::socklen_t,
                    )
                };
                if rc != 0 {
                    let err = io::Error::last_os_error();
                    if err.raw_os_error() != Some(libc::EPERM) {
                        return Err(err);
                    }
                }
            }
        }

        if protect_from_vpn {
            let mark = ANDROID_FWMARK_PROTECTED_FROM_VPN;
            let rc = unsafe {
                libc::setsockopt(
                    fd,
                    libc::SOL_SOCKET,
                    libc::SO_MARK,
                    &mark as *const _ as *const libc::c_void,
                    std::mem::size_of::<libc::c_int>() as libc::socklen_t,
                )
            };
            if rc != 0 {
                let err = io::Error::last_os_error();
                if err.raw_os_error() != Some(libc::EPERM) {
                    return Err(err);
                }
            }
        }

        // Non-blocking connect with poll() timeout
        let flags = unsafe { libc::fcntl(fd, libc::F_GETFL, 0) };
        if flags >= 0 {
            unsafe {
                libc::fcntl(fd, libc::F_SETFL, flags | libc::O_NONBLOCK);
            }
        }

        let rc = match addr {
            SocketAddr::V4(v4) => {
                let sin = libc::sockaddr_in {
                    sin_family: libc::AF_INET as libc::sa_family_t,
                    sin_port: v4.port().to_be(),
                    sin_addr: libc::in_addr {
                        s_addr: u32::from_ne_bytes(v4.ip().octets()),
                    },
                    sin_zero: [0; 8],
                };
                unsafe {
                    libc::connect(
                        fd,
                        &sin as *const libc::sockaddr_in as *const libc::sockaddr,
                        std::mem::size_of::<libc::sockaddr_in>() as libc::socklen_t,
                    )
                }
            }
            SocketAddr::V6(v6) => {
                let sin6 = libc::sockaddr_in6 {
                    sin6_family: libc::AF_INET6 as libc::sa_family_t,
                    sin6_port: v6.port().to_be(),
                    sin6_flowinfo: v6.flowinfo(),
                    sin6_addr: libc::in6_addr {
                        s6_addr: v6.ip().octets(),
                    },
                    sin6_scope_id: v6.scope_id(),
                };
                unsafe {
                    libc::connect(
                        fd,
                        &sin6 as *const libc::sockaddr_in6 as *const libc::sockaddr,
                        std::mem::size_of::<libc::sockaddr_in6>() as libc::socklen_t,
                    )
                }
            }
        };

        if rc != 0 {
            let err = io::Error::last_os_error();
            if err.raw_os_error() != Some(libc::EINPROGRESS) {
                return Err(err);
            }
            let mut pfd = libc::pollfd {
                fd,
                events: libc::POLLOUT,
                revents: 0,
            };
            let prc = unsafe { libc::poll(&mut pfd, 1, timeout.as_millis() as libc::c_int) };
            if prc == 0 {
                return Err(io::Error::new(io::ErrorKind::TimedOut, "connect timeout"));
            } else if prc < 0 {
                return Err(io::Error::last_os_error());
            }
            let mut so_err: libc::c_int = 0;
            let mut len = std::mem::size_of::<libc::c_int>() as libc::socklen_t;
            let grc = unsafe {
                libc::getsockopt(
                    fd,
                    libc::SOL_SOCKET,
                    libc::SO_ERROR,
                    &mut so_err as *mut _ as *mut libc::c_void,
                    &mut len,
                )
            };
            if grc != 0 {
                return Err(io::Error::last_os_error());
            }
            if so_err != 0 {
                return Err(io::Error::from_raw_os_error(so_err));
            }
        }

        if flags >= 0 {
            unsafe {
                libc::fcntl(fd, libc::F_SETFL, flags & !libc::O_NONBLOCK);
            }
        }

        let one: libc::c_int = 1;
        unsafe {
            libc::setsockopt(
                fd,
                libc::IPPROTO_TCP,
                libc::TCP_NODELAY,
                &one as *const _ as *const libc::c_void,
                std::mem::size_of::<libc::c_int>() as libc::socklen_t,
            );
        }

        Ok(())
    };

    if let Err(e) = setup() {
        unsafe {
            libc::close(fd);
        }
        return Err(e);
    }

    let stream = unsafe {
        use std::os::unix::io::FromRawFd;
        TcpStream::from_raw_fd(fd)
    };
    let _ = stream.set_read_timeout(Some(timeout));
    let _ = stream.set_write_timeout(Some(timeout));
    let _ = stream.as_raw_fd();
    Ok(stream)
}

fn connect_tcp_with_fallback(
    host: &str,
    port: u16,
    candidates: &[CellCandidate],
    timeout: Duration,
) -> io::Result<(TcpStream, String)> {
    let addrs = resolve_target_addrs(host, port, candidates)?;
    let per_try_timeout = timeout.min(Duration::from_secs(4));
    let mut last_err: Option<io::Error> = None;

    for cand in candidates.iter().take(MAX_CONNECT_CANDIDATES) {
        for addr in pick_addrs_for_family(&addrs, cand.has_ipv4) {
            match connect_single_tcp(addr, Some(&cand.name), true, per_try_timeout) {
                Ok(stream) => {
                    let _ = stream.set_read_timeout(Some(timeout));
                    let _ = stream.set_write_timeout(Some(timeout));
                    return Ok((stream, cand.name.clone()));
                }
                Err(e) => {
                    last_err = Some(io::Error::new(
                        e.kind(),
                        format!("{} [{}]", e, cand.name),
                    ));
                }
            }
        }
    }

    // Final fallback: unbound default route (covers 464XLAT/carrier routing quirks and active TPROXY bypass).
    for addr in pick_addrs_for_family(&addrs, true) {
        match connect_single_tcp(addr, None, false, timeout) {
            Ok(stream) => return Ok((stream, String::from("default"))),
            Err(e) => {
                last_err = Some(io::Error::new(e.kind(), format!("{} [default]", e)));
            }
        }
    }

    Err(last_err.unwrap_or_else(|| io::Error::new(io::ErrorKind::TimedOut, "connect failed")))
}

fn build_tls_config() -> Arc<ClientConfig> {
    let mut root_store = RootCertStore::empty();
    root_store.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
    let provider = Arc::new(rustls::crypto::ring::default_provider());
    let config = ClientConfig::builder_with_provider(provider)
        .with_safe_default_protocol_versions()
        .expect("default TLS protocol versions")
        .with_root_certificates(root_store)
        .with_no_client_auth();
    Arc::new(config)
}

fn http_get(
    url: &str,
    tls_config: &Arc<ClientConfig>,
    candidates: &[CellCandidate],
    referer: &str,
    accept: &str,
    range_bytes: Option<usize>,
    max_body_bytes: usize,
    timeout: Duration,
) -> io::Result<(HttpResult, String)> {
    let mut current_url = url.to_string();
    let started = Instant::now();

    for _ in 0..=MAX_REDIRECTS {
        let parsed = parse_url(&current_url)
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "invalid URL"))?;
        let origin = referer.trim_end_matches('/');
        let mut req = format!(
            "GET {} HTTP/1.1\r\nHost: {}\r\nUser-Agent: {}\r\nAccept: {}\r\nAccept-Language: en-US,en;q=0.9\r\nConnection: close\r\nCache-Control: no-cache, no-store\r\nPragma: no-cache\r\n",
            parsed.path_and_query,
            host_header(&parsed),
            BROWSER_UA,
            accept
        );
        if !referer.is_empty() {
            req.push_str(&format!("Referer: {}\r\nOrigin: {}\r\n", referer, origin));
        } else {
            req.push_str("Sec-Fetch-Dest: document\r\nSec-Fetch-Mode: navigate\r\nSec-Fetch-Site: none\r\n");
        }
        if let Some(n) = range_bytes {
            if n > 0 {
                req.push_str(&format!("Range: bytes=0-{}\r\n", n - 1));
            }
        }
        req.push_str("\r\n");

        let (tcp, used_iface) =
            connect_tcp_with_fallback(&parsed.host, parsed.port, candidates, timeout)?;
        let res = if parsed.scheme == "https" {
            let server_name = rustls::pki_types::ServerName::try_from(parsed.host.clone())
                .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "bad SNI host"))?;
            let conn = ClientConnection::new(Arc::clone(tls_config), server_name)
                .map_err(|e| io::Error::new(io::ErrorKind::Other, format!("TLS: {}", e)))?;
            let mut stream = StreamOwned::new(conn, tcp);
            perform_http_exchange(&mut stream, req.as_bytes(), max_body_bytes, started)?
        } else {
            let mut stream = tcp;
            perform_http_exchange(&mut stream, req.as_bytes(), max_body_bytes, started)?
        };

        if matches!(res.status_code, 301 | 302 | 303 | 307 | 308) {
            if let Some(loc) = res.location.as_deref() {
                let next_url = if loc.starts_with("http://") || loc.starts_with("https://") {
                    loc.to_string()
                } else if loc.starts_with('/') {
                    format!("{}://{}{}", parsed.scheme, host_header(&parsed), loc)
                } else {
                    return Ok((res, used_iface));
                };
                current_url = next_url;
                continue;
            }
        }
        return Ok((res, used_iface));
    }

    Err(io::Error::new(io::ErrorKind::Other, "too many redirects"))
}

const ACTIVE_TRAFFIC_SKIP_BYTES: u64 = 8 * 1024;
const KEEP_ALIVE_REUSE_MAX_INTERVAL_SEC: u64 = 60;
const KEEP_ALIVE_IDLE_MAX_SECS: u64 = 75;

enum PulseStream {
    Plain(TcpStream),
    Tls(StreamOwned<ClientConnection, TcpStream>),
}

impl Read for PulseStream {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        match self {
            PulseStream::Plain(s) => s.read(buf),
            PulseStream::Tls(s) => s.read(buf),
        }
    }
}

impl Write for PulseStream {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        match self {
            PulseStream::Plain(s) => s.write(buf),
            PulseStream::Tls(s) => s.write(buf),
        }
    }

    fn flush(&mut self) -> io::Result<()> {
        match self {
            PulseStream::Plain(s) => s.flush(),
            PulseStream::Tls(s) => s.flush(),
        }
    }
}

struct CachedPulseConn {
    scheme: String,
    host: String,
    port: u16,
    used_iface: String,
    last_used: Instant,
    stream: PulseStream,
}

struct ReusablePulseClient {
    slot: Option<CachedPulseConn>,
    /// Custom target that refused HEAD, so later pulses go straight to GET.
    head_rejected_url: Option<String>,
}

impl ReusablePulseClient {
    fn new() -> Self {
        Self {
            slot: None,
            head_rejected_url: None,
        }
    }

    fn clear(&mut self) {
        self.slot = None;
    }

    fn take_matching(&mut self, scheme: &str, host: &str, port: u16) -> Option<CachedPulseConn> {
        let matches = self.slot.as_ref().map_or(false, |c| {
            c.scheme == scheme
                && c.host.eq_ignore_ascii_case(host)
                && c.port == port
                && c.last_used.elapsed() < Duration::from_secs(KEEP_ALIVE_IDLE_MAX_SECS)
        });
        if matches {
            self.slot.take()
        } else {
            self.slot = None;
            None
        }
    }

    fn build_request(
        method: &str,
        parsed: &ParsedUrl,
        referer: &str,
        accept: &str,
        range_bytes: Option<usize>,
        keep_alive: bool,
    ) -> String {
        let origin = referer.trim_end_matches('/');
        let conn_hdr = if keep_alive { "keep-alive" } else { "close" };
        let mut req = format!(
            "{} {} HTTP/1.1\r\nHost: {}\r\nUser-Agent: {}\r\nAccept: {}\r\nAccept-Language: en-US,en;q=0.9\r\nConnection: {}\r\nCache-Control: no-cache, no-store\r\nPragma: no-cache\r\n",
            method,
            parsed.path_and_query,
            host_header(parsed),
            BROWSER_UA,
            accept,
            conn_hdr
        );
        if !referer.is_empty() {
            req.push_str(&format!("Referer: {}\r\nOrigin: {}\r\n", referer, origin));
        } else {
            req.push_str("Sec-Fetch-Dest: document\r\nSec-Fetch-Mode: navigate\r\nSec-Fetch-Site: none\r\n");
        }
        if let Some(n) = range_bytes {
            if n > 0 {
                req.push_str(&format!("Range: bytes=0-{}\r\n", n - 1));
            }
        }
        req.push_str("\r\n");
        req
    }

    fn open_stream(
        parsed: &ParsedUrl,
        tls_config: &Arc<ClientConfig>,
        candidates: &[CellCandidate],
        timeout: Duration,
    ) -> io::Result<(PulseStream, String)> {
        let (tcp, used_iface) =
            connect_tcp_with_fallback(&parsed.host, parsed.port, candidates, timeout)?;
        if parsed.scheme == "https" {
            let server_name = rustls::pki_types::ServerName::try_from(parsed.host.clone())
                .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "bad SNI host"))?;
            let conn = ClientConnection::new(Arc::clone(tls_config), server_name)
                .map_err(|e| io::Error::new(io::ErrorKind::Other, format!("TLS: {}", e)))?;
            Ok((PulseStream::Tls(StreamOwned::new(conn, tcp)), used_iface))
        } else {
            Ok((PulseStream::Plain(tcp), used_iface))
        }
    }

    fn single_pulse(
        &mut self,
        method: &str,
        url: &str,
        referer: &str,
        accept: &str,
        range_bytes: Option<usize>,
        max_body_bytes: usize,
        keep_alive: bool,
        tls_config: &Arc<ClientConfig>,
        candidates: &[CellCandidate],
        timeout: Duration,
    ) -> io::Result<(HttpResult, String, bool)> {
        let parsed = parse_url(url)
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "invalid URL"))?;
        let req = Self::build_request(method, &parsed, referer, accept, range_bytes, keep_alive);

        // A redirect answer already proves the path is alive, so HEAD pulses never follow it.
        let follows_redirect = |status_code: u16| {
            method != "HEAD" && matches!(status_code, 301 | 302 | 303 | 307 | 308)
        };

        // Try reusing the persistent HTTP/TLS connection first (saves full TCP + TLS handshake).
        if keep_alive {
            if let Some(mut cached) = self.take_matching(&parsed.scheme, &parsed.host, parsed.port) {
                let started = Instant::now();
                if let Ok((res, reusable)) = perform_http_exchange_ex(
                    &mut cached.stream,
                    req.as_bytes(),
                    max_body_bytes,
                    started,
                    true,
                ) {
                    if !follows_redirect(res.status_code) {
                        let iface = cached.used_iface.clone();
                        if reusable {
                            cached.last_used = Instant::now();
                            self.slot = Some(cached);
                        }
                        return Ok((res, iface, true));
                    }
                }
            }
        } else {
            self.clear();
        }

        // Fresh connect (rustls still uses in-memory TLS session ticket resumption automatically).
        let mut current_url = url.to_string();
        let started = Instant::now();
        for hop in 0..=MAX_REDIRECTS {
            let hop_parsed = parse_url(&current_url)
                .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "invalid URL"))?;
            let hop_keep_alive = keep_alive && hop == 0;
            let hop_req = Self::build_request(method, &hop_parsed, referer, accept, range_bytes, hop_keep_alive);
            let (mut stream, used_iface) =
                Self::open_stream(&hop_parsed, tls_config, candidates, timeout)?;
            let (res, reusable) = perform_http_exchange_ex(
                &mut stream,
                hop_req.as_bytes(),
                max_body_bytes,
                started,
                hop_keep_alive,
            )?;
            if follows_redirect(res.status_code) {
                if let Some(loc) = res.location.as_deref() {
                    let next_url = if loc.starts_with("http://") || loc.starts_with("https://") {
                        loc.to_string()
                    } else if loc.starts_with('/') {
                        format!("{}://{}{}", hop_parsed.scheme, host_header(&hop_parsed), loc)
                    } else {
                        return Ok((res, used_iface, false));
                    };
                    current_url = next_url;
                    continue;
                }
            }
            if hop_keep_alive && reusable {
                self.slot = Some(CachedPulseConn {
                    scheme: hop_parsed.scheme,
                    host: hop_parsed.host,
                    port: hop_parsed.port,
                    used_iface: used_iface.clone(),
                    last_used: Instant::now(),
                    stream,
                });
            }
            return Ok((res, used_iface, false));
        }

        Err(io::Error::new(io::ErrorKind::Other, "too many redirects"))
    }

    fn execute(
        &mut self,
        ep: &Endpoint,
        pulse_bytes: usize,
        keep_alive: bool,
        tls_config: &Arc<ClientConfig>,
        candidates: &[CellCandidate],
    ) -> Result<(u64, u64, f64, u16, String, bool), String> {
        let is_custom = ep.source == "Custom";
        let is_hutch = is_hutch_target(&ep.url) || is_hutch_target(&ep.display_host);
        let referer = if ep.source == "Fast.com" {
            "https://fast.com/"
        } else if ep.source == "Ookla" || ep.source == "Speedtest" {
            "https://www.speedtest.net/"
        } else {
            ""
        };

        let use_head = is_custom
            && pulse_bytes <= HEAD_PULSE_MAX_BYTES
            && self.head_rejected_url.as_deref() != Some(ep.url.as_str());

        let mut run_attempt = |method: &str, url: &str, clean_browser_get: bool, force_fresh: bool| -> io::Result<(HttpResult, String, bool)> {
            if force_fresh {
                self.clear();
            }
            let req_url = if clean_browser_get {
                url.to_string()
            } else {
                append_cache_buster(url, epoch_nanos())
            };
            let req_referer = if clean_browser_get { "" } else { referer };
            let req_accept = if clean_browser_get {
                "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
            } else {
                "*/*"
            };
            let req_range = if clean_browser_get || method == "HEAD" {
                None
            } else {
                Some(pulse_bytes)
            };
            self.single_pulse(
                method,
                &req_url,
                req_referer,
                req_accept,
                req_range,
                pulse_bytes,
                keep_alive,
                tls_config,
                candidates,
                Duration::from_secs(8),
            )
        };

        let mut head_result = None;
        let mut head_refused = false;
        if use_head {
            match run_attempt("HEAD", &ep.url, is_hutch, false) {
                Ok(ok) if (200..=399).contains(&ok.0.status_code) => head_result = Some(ok),
                // Some firewalls drop HEAD without an answer. It only counts as refused if GET works.
                _ => head_refused = true,
            }
        }
        let first = match head_result {
            Some(ok) => Ok(ok),
            None => run_attempt("GET", &ep.url, is_hutch, false),
        };
        let (mut res, mut used_iface, mut reused) = match first {
            Ok(ok) => ok,
            Err(err)
                if ep.source == "Ookla"
                    && ep.url.starts_with("https://")
                    && (err.to_string().contains("TLS:") || err.kind() == io::ErrorKind::InvalidData) =>
            {
                let http_url = ep.url.replacen("https://", "http://", 1);
                match run_attempt("GET", &http_url, false, true) {
                    Ok(ok) => ok,
                    Err(e) => {
                        self.clear();
                        return Err(format!("{}", e));
                    }
                }
            }
            Err(err) => {
                self.clear();
                return Err(format!("{}", err));
            }
        };

        if res.status_code == 403 && !is_hutch {
            if let Ok((retry_res, retry_iface, retry_reused)) = run_attempt("GET", &ep.url, true, true) {
                res = retry_res;
                used_iface = retry_iface;
                reused = retry_reused;
            }
        }

        if !is_keepalive_status_ok(res.status_code, is_custom) {
            self.clear();
            return Err(format!("HTTP {} from {}", res.status_code, ep.display_host));
        }

        if head_refused {
            self.head_rejected_url = Some(ep.url.clone());
        }

        let bytes = res.body.len() as u64;
        let mbps = if bytes >= 1024 && (200..=399).contains(&res.status_code) {
            let dl_ms = res.total_ms.saturating_sub(res.ttfb_ms).max(15);
            let div_ms = if bytes >= 32 * 1024 {
                dl_ms
            } else {
                res.total_ms.max(1)
            };
            (bytes as f64 * 8.0) / (div_ms as f64 * 1000.0)
        } else {
            -1.0
        };
        Ok((res.ttfb_ms, bytes, mbps, res.status_code, used_iface, reused))
    }
}

fn is_physical_cellular_iface(raw_name: &str) -> bool {
    let name = raw_name.trim().to_ascii_lowercase();
    if name.is_empty() {
        return false;
    }
    const EXCLUDED: &[&str] = &[
        "lo", "tun", "tap", "ppp", "wg", "v4-", "dummy", "veth", "docker", "ifb", "sit",
        "ip6tnl", "rmnet_r_ims", "rmnet_ims", "wlan", "eth", "p2p", "br-", "bond",
    ];
    if EXCLUDED.iter().any(|p| name == *p || name.starts_with(p)) {
        return false;
    }
    const INCLUDED: &[&str] = &["rmnet", "ccmni", "pdp", "seth", "wwan"];
    INCLUDED.iter().any(|p| name.starts_with(p))
}

fn parse_cellular_total_bytes(proc_net_dev: &str) -> Option<u64> {
    let mut total = 0u64;
    let mut matched = false;
    for line in proc_net_dev.lines() {
        let Some((iface, rest)) = line.split_once(':') else {
            continue;
        };
        if !is_physical_cellular_iface(iface) {
            continue;
        }
        let mut fields = rest.split_whitespace();
        let Some(rx) = fields.next().and_then(|s| s.parse::<u64>().ok()) else {
            continue;
        };
        let Some(tx) = fields.nth(7).and_then(|s| s.parse::<u64>().ok()) else {
            continue;
        };
        total = total.saturating_add(rx).saturating_add(tx);
        matched = true;
    }
    if matched { Some(total) } else { None }
}

fn read_cellular_total_bytes() -> Option<u64> {
    fs::read_to_string("/proc/net/dev")
        .ok()
        .and_then(|s| parse_cellular_total_bytes(&s))
}

fn should_skip_pulse_for_active_traffic(
    prev_total: Option<u64>,
    current_total: Option<u64>,
    min_delta_bytes: u64,
) -> bool {
    match (prev_total, current_total) {
        (Some(prev), Some(curr)) => curr >= prev && (curr - prev) >= min_delta_bytes,
        _ => false,
    }
}

fn has_complete_chunked_body(input: &[u8]) -> bool {
    let mut pos = 0usize;
    while pos < input.len() {
        let Some(rel_end) = input[pos..].windows(2).position(|w| w == b"\r\n") else {
            return false;
        };
        let size_line = String::from_utf8_lossy(&input[pos..pos + rel_end]);
        let hex = size_line.split(';').next().unwrap_or("").trim();
        let Ok(chunk_len) = usize::from_str_radix(hex, 16) else {
            return false;
        };
        pos += rel_end + 2;
        if chunk_len == 0 {
            return pos + 2 <= input.len() && &input[pos..pos + 2] == b"\r\n";
        }
        let Some(next) = pos.checked_add(chunk_len).and_then(|end| end.checked_add(2)) else {
            return false;
        };
        if next > input.len() {
            return false;
        }
        pos = next;
    }
    false
}

fn perform_http_exchange<S: Read + Write>(
    stream: &mut S,
    request: &[u8],
    max_body_bytes: usize,
    started: Instant,
) -> io::Result<HttpResult> {
    perform_http_exchange_ex(stream, request, max_body_bytes, started, false).map(|(r, _)| r)
}

fn perform_http_exchange_ex<S: Read + Write>(
    stream: &mut S,
    request: &[u8],
    max_body_bytes: usize,
    started: Instant,
    allow_keep_alive: bool,
) -> io::Result<(HttpResult, bool)> {
    stream.write_all(request)?;
    stream.flush()?;

    let mut raw = Vec::with_capacity(4096);
    let mut buf = [0u8; 8192];
    let mut ttfb_ms: Option<u64> = None;

    let header_end = loop {
        if started.elapsed() > MAX_EXCHANGE_DURATION {
            return Err(io::Error::new(io::ErrorKind::TimedOut, "HTTP response too slow"));
        }
        match stream.read(&mut buf) {
            Ok(0) => {
                return Err(io::Error::new(
                    io::ErrorKind::UnexpectedEof,
                    "empty HTTP response",
                ));
            }
            Ok(n) => {
                if ttfb_ms.is_none() {
                    ttfb_ms = Some(started.elapsed().as_millis().max(1) as u64);
                }
                raw.extend_from_slice(&buf[..n]);
                if let Some(pos) = find_header_end(&raw) {
                    break pos;
                }
                if raw.len() > MAX_HEADER_BYTES {
                    return Err(io::Error::new(
                        io::ErrorKind::InvalidData,
                        "HTTP headers too large",
                    ));
                }
            }
            Err(e) => return Err(e),
        }
    };

    let header_str = String::from_utf8_lossy(&raw[..header_end]);
    let mut lines = header_str.split("\r\n");
    let status_line = lines.next().unwrap_or("");
    let is_http_10 = status_line.starts_with("HTTP/1.0");
    let status_code = status_line
        .split_whitespace()
        .nth(1)
        .and_then(|s| s.parse::<u16>().ok())
        .unwrap_or(0);

    let mut is_chunked = false;
    let mut location: Option<String> = None;
    let mut content_length: Option<usize> = None;
    let mut server_wants_close = is_http_10;
    for line in lines {
        if let Some((k, v)) = line.split_once(':') {
            let kl = k.trim().to_ascii_lowercase();
            let vt = v.trim();
            match kl.as_str() {
                "transfer-encoding" => {
                    if vt.to_ascii_lowercase().contains("chunked") {
                        is_chunked = true;
                    }
                }
                "connection" => {
                    let vl = vt.to_ascii_lowercase();
                    if vl.contains("close") {
                        server_wants_close = true;
                    } else if vl.contains("keep-alive") {
                        server_wants_close = false;
                    }
                }
                "location" => location = Some(vt.to_string()),
                "content-length" => content_length = vt.parse::<usize>().ok(),
                _ => {}
            }
        }
    }

    let body_start = header_end + 4;
    let mut body_raw = raw[body_start..].to_vec();
    let is_head = request.starts_with(b"HEAD ");
    let should_read_body = if is_head {
        false
    } else if allow_keep_alive {
        content_length.is_some() || is_chunked || matches!(status_code, 200..=299)
    } else {
        matches!(status_code, 200..=299)
    };
    let read_target = match content_length {
        Some(cl) => cl.min(max_body_bytes),
        None => max_body_bytes,
    };

    if should_read_body && body_raw.len() < read_target {
        while body_raw.len() < read_target {
            if STOP_FLAG.load(Ordering::SeqCst) || started.elapsed() > MAX_EXCHANGE_DURATION {
                server_wants_close = true;
                break;
            }
            if is_chunked && has_complete_chunked_body(&body_raw) {
                break;
            }
            let remaining = read_target - body_raw.len();
            let to_read = buf.len().min(remaining);
            match stream.read(&mut buf[..to_read]) {
                Ok(0) => {
                    server_wants_close = true;
                    break;
                }
                Ok(n) => body_raw.extend_from_slice(&buf[..n]),
                Err(ref e)
                    if e.kind() == io::ErrorKind::WouldBlock
                        || e.kind() == io::ErrorKind::TimedOut =>
                {
                    server_wants_close = true;
                    break;
                }
                Err(_) => {
                    server_wants_close = true;
                    break;
                }
            }
        }
    }

    let framed_complete = match (content_length, is_chunked) {
        _ if is_head => body_raw.is_empty(),
        (Some(cl), false) => cl <= max_body_bytes && body_raw.len() == cl,
        (_, true) => has_complete_chunked_body(&body_raw),
        (None, false) => matches!(status_code, 204 | 304) && body_raw.is_empty(),
    };
    let reusable = allow_keep_alive && !server_wants_close && framed_complete;

    let body = if is_chunked {
        decode_chunked(&body_raw)
    } else {
        body_raw
    };

    Ok((
        HttpResult {
            status_code,
            location,
            body,
            ttfb_ms: ttfb_ms.unwrap_or(1),
            total_ms: started.elapsed().as_millis().max(1) as u64,
        },
        reusable,
    ))
}

fn find_header_end(buf: &[u8]) -> Option<usize> {
    buf.windows(4).position(|w| w == b"\r\n\r\n")
}

fn decode_chunked(input: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(input.len());
    let mut pos = 0usize;
    while pos < input.len() {
        let Some(rel_end) = input[pos..].windows(2).position(|w| w == b"\r\n") else {
            break;
        };
        let size_line = String::from_utf8_lossy(&input[pos..pos + rel_end]);
        let hex = size_line.split(';').next().unwrap_or("").trim();
        let Ok(chunk_len) = usize::from_str_radix(hex, 16) else {
            break;
        };
        if chunk_len == 0 {
            break;
        }
        pos += rel_end + 2;
        let end = pos.saturating_add(chunk_len).min(input.len());
        out.extend_from_slice(&input[pos..end]);
        pos = end;
        if input.get(pos..pos + 2) == Some(b"\r\n") {
            pos += 2;
        }
    }
    out
}

fn extract_json_string(obj: &str, key: &str) -> Option<String> {
    let needle = format!("\"{}\"", key);
    let mut idx = obj.find(&needle)? + needle.len();
    let bytes = obj.as_bytes();
    while idx < bytes.len() && bytes[idx].is_ascii_whitespace() {
        idx += 1;
    }
    if bytes.get(idx) != Some(&b':') {
        return None;
    }
    idx += 1;
    while idx < bytes.len() && bytes[idx].is_ascii_whitespace() {
        idx += 1;
    }
    if bytes.get(idx) != Some(&b'"') {
        return None;
    }
    idx += 1;
    let start = idx;
    while idx < bytes.len() {
        if bytes[idx] == b'"' && bytes[idx.saturating_sub(1)] != b'\\' {
            let val = &obj[start..idx];
            return Some(val.replace("\\/", "/"));
        }
        idx += 1;
    }
    None
}

fn extract_json_https_functional(obj: &str) -> bool {
    let needle = "\"https_functional\"";
    let Some(pos) = obj.find(needle) else {
        return false;
    };
    let rest = obj[pos + needle.len()..].trim_start();
    let Some(rest) = rest.strip_prefix(':') else {
        return false;
    };
    let rest = rest.trim_start();
    rest.starts_with("1") || rest.starts_with("\"1\"")
}

fn extract_speedtest_endpoints_from_json(json: &str, pulse_bytes: usize) -> Vec<Endpoint> {
    let mut out = Vec::new();
    let mut start = 0usize;
    while let Some(rel_open) = json[start..].find('{') {
        let open = start + rel_open;
        let Some(rel_close) = json[open..].find('}') else {
            break;
        };
        let close = open + rel_close + 1;
        let obj = &json[open..close];
        start = close;

        let host_port = extract_json_string(obj, "host").or_else(|| {
            extract_json_string(obj, "url").and_then(|u| {
                parse_url(&u).map(|p| {
                    if p.port == 80 || p.port == 443 {
                        p.host
                    } else {
                        format!("{}:{}", p.host, p.port)
                    }
                })
            })
        });
        let Some(hp) = host_port else { continue };
        if hp.is_empty() || out.iter().any(|e: &Endpoint| e.display_host.eq_ignore_ascii_case(&hp)) {
            continue;
        }
        let scheme = if extract_json_https_functional(obj) {
            "https"
        } else {
            "http"
        };
        let url = if pulse_bytes <= 1024 {
            format!("{}://{}/speedtest/latency.txt", scheme, hp)
        } else {
            format!("{}://{}/download?size={}", scheme, hp, pulse_bytes)
        };
        out.push(Endpoint {
            url,
            display_host: hp,
            source: "Ookla",
        });
    }
    out
}

fn extract_speedtest_endpoints_from_xml(xml: &str, pulse_bytes: usize) -> Vec<Endpoint> {
    let mut out = Vec::new();
    let mut start = 0usize;
    let needle = "host=\"";
    while let Some(rel) = xml[start..].find(needle) {
        let val_start = start + rel + needle.len();
        let Some(rel_end) = xml[val_start..].find('"') else {
            break;
        };
        let hp = xml[val_start..val_start + rel_end].trim().to_string();
        start = val_start + rel_end + 1;
        if hp.is_empty() || out.iter().any(|e: &Endpoint| e.display_host.eq_ignore_ascii_case(&hp)) {
            continue;
        }
        let url = if pulse_bytes <= 1024 {
            format!("http://{}/speedtest/latency.txt", hp)
        } else {
            format!("http://{}/download?size={}", hp, pulse_bytes)
        };
        out.push(Endpoint {
            url,
            display_host: hp,
            source: "Ookla",
        });
    }
    out
}

fn extract_fast_endpoints_from_json(json: &str) -> Vec<Endpoint> {
    let mut out = Vec::new();
    let mut start = 0usize;
    let needle = "\"url\"";
    while let Some(rel) = json[start..].find(needle) {
        let pos = start + rel;
        start = pos + needle.len();
        let Some(url) = extract_json_string(&json[pos..], "url") else {
            continue;
        };
        let Some(parsed) = parse_url(&url) else {
            continue;
        };
        if parsed.host.contains("nflxvideo.net") || parsed.host.contains("fast.com") {
            if !out.iter().any(|e: &Endpoint| e.url == url) {
                out.push(Endpoint {
                    url,
                    display_host: parsed.host,
                    source: "Fast.com",
                });
            }
        }
    }
    out
}

fn fetch_text(
    url: &str,
    tls_config: &Arc<ClientConfig>,
    candidates: &[CellCandidate],
    referer: &str,
    accept: &str,
) -> Option<String> {
    let (res, _) = http_get(
        url,
        tls_config,
        candidates,
        referer,
        accept,
        None,
        MAX_TEXT_BODY_BYTES,
        Duration::from_secs(5),
    )
    .ok()?;
    if !(200..=299).contains(&res.status_code) {
        return None;
    }
    String::from_utf8(res.body).ok()
}

fn fetch_speedtest_endpoints(
    tls_config: &Arc<ClientConfig>,
    candidates: &[CellCandidate],
    pulse_bytes: usize,
) -> Vec<Endpoint> {
    if let Some(json) = fetch_text(
        OOKLA_JSON_API,
        tls_config,
        candidates,
        "https://www.speedtest.net/",
        "application/json",
    ) {
        let list = extract_speedtest_endpoints_from_json(&json, pulse_bytes);
        if !list.is_empty() {
            return list;
        }
    }
    if let Some(xml) = fetch_text(
        OOKLA_XML_API,
        tls_config,
        candidates,
        "https://www.speedtest.net/",
        "application/xml,text/xml",
    ) {
        return extract_speedtest_endpoints_from_xml(&xml, pulse_bytes);
    }
    Vec::new()
}

fn fetch_fast_endpoints(
    tls_config: &Arc<ClientConfig>,
    candidates: &[CellCandidate],
) -> Vec<Endpoint> {
    if let Some(json) = fetch_text(
        FAST_COM_API,
        tls_config,
        candidates,
        "https://fast.com/",
        "application/json",
    ) {
        return extract_fast_endpoints_from_json(&json);
    }
    Vec::new()
}

fn cloudflare_fallback(pulse_bytes: usize) -> Endpoint {
    Endpoint {
        url: format!(
            "https://speed.cloudflare.com/__down?bytes={}",
            pulse_bytes.max(1024)
        ),
        display_host: String::from("speed.cloudflare.com"),
        source: "Cloudflare",
    }
}

fn resolve_endpoints(
    cfg: &Config,
    tls_config: &Arc<ClientConfig>,
    cell_candidates: &[CellCandidate],
) -> Vec<Endpoint> {
    let mut candidates = Vec::new();
    match cfg.mode {
        1 => {
            candidates.extend(fetch_speedtest_endpoints(
                tls_config,
                cell_candidates,
                cfg.pulse_bytes,
            ));
            candidates.push(Endpoint {
                url: String::from("https://www.speedtest.net/"),
                display_host: String::from("www.speedtest.net"),
                source: "Speedtest",
            });
            candidates.push(cloudflare_fallback(cfg.pulse_bytes));
        }
        2 => {
            candidates.extend(fetch_fast_endpoints(tls_config, cell_candidates));
            candidates.push(Endpoint {
                url: String::from("https://fast.com/"),
                display_host: String::from("fast.com"),
                source: "Fast.com",
            });
            candidates.push(cloudflare_fallback(cfg.pulse_bytes));
        }
        3 => {
            let t = cfg.custom_target.trim();
            if t.is_empty() {
                candidates.extend(fetch_speedtest_endpoints(
                    tls_config,
                    cell_candidates,
                    cfg.pulse_bytes,
                ));
                candidates.extend(fetch_fast_endpoints(tls_config, cell_candidates));
                candidates.push(cloudflare_fallback(cfg.pulse_bytes));
            } else if t.starts_with("http://") || t.starts_with("https://") {
                let host = parse_url(t)
                    .map(|p| p.host)
                    .unwrap_or_else(|| t.to_string());
                candidates.push(Endpoint {
                    url: t.to_string(),
                    display_host: host,
                    source: "Custom",
                });
            } else if !t.contains('/') && t.contains("speedtest.net") {
                candidates.extend(fetch_speedtest_endpoints(
                    tls_config,
                    cell_candidates,
                    cfg.pulse_bytes,
                ));
                candidates.push(Endpoint {
                    url: format!("https://{}/", t),
                    display_host: t.to_string(),
                    source: "Custom",
                });
            } else if !t.contains('/') && t.contains("ooklaserver.net") {
                let path = if cfg.pulse_bytes <= 1024 {
                    String::from("/speedtest/latency.txt")
                } else {
                    format!("/download?size={}", cfg.pulse_bytes)
                };
                candidates.push(Endpoint {
                    url: format!("https://{}{}", t, path),
                    display_host: t.to_string(),
                    source: "Ookla",
                });
                candidates.push(Endpoint {
                    url: format!("http://{}{}", t, path),
                    display_host: t.to_string(),
                    source: "Ookla",
                });
            } else if !t.contains('/') && t.contains("fast.com") {
                candidates.extend(fetch_fast_endpoints(tls_config, cell_candidates));
                candidates.push(Endpoint {
                    url: String::from("https://fast.com/"),
                    display_host: String::from("fast.com"),
                    source: "Fast.com",
                });
            } else {
                candidates.push(Endpoint {
                    url: format!("https://{}/", t),
                    display_host: t.to_string(),
                    source: "Custom",
                });
                candidates.push(Endpoint {
                    url: format!("http://{}/", t),
                    display_host: t.to_string(),
                    source: "Custom",
                });
            }
        }
        _ => {
            candidates.extend(
                fetch_speedtest_endpoints(tls_config, cell_candidates, cfg.pulse_bytes)
                    .into_iter()
                    .take(4),
            );
            candidates.extend(
                fetch_fast_endpoints(tls_config, cell_candidates)
                    .into_iter()
                    .take(3),
            );
            candidates.push(Endpoint {
                url: String::from("https://www.speedtest.net/"),
                display_host: String::from("www.speedtest.net"),
                source: "Speedtest",
            });
            candidates.push(Endpoint {
                url: String::from("https://fast.com/"),
                display_host: String::from("fast.com"),
                source: "Fast.com",
            });
            candidates.push(cloudflare_fallback(cfg.pulse_bytes));
        }
    }

    // Deduplicate preserving order
    let mut unique: Vec<Endpoint> = Vec::new();
    for ep in candidates {
        if !unique.iter().any(|u| u.url == ep.url) {
            unique.push(ep);
        }
    }
    if unique.len() <= 1 {
        return unique;
    }

    // Quick probe top 4 candidates to sort healthy lowest-RTT first
    let mut scored: Vec<(u64, Endpoint)> = Vec::new();
    let mut others: Vec<Endpoint> = Vec::new();
    for (idx, ep) in unique.into_iter().enumerate() {
        if idx < 4 && !STOP_FLAG.load(Ordering::SeqCst) {
            let is_custom = ep.source == "Custom";
            let is_hutch = is_hutch_target(&ep.url) || is_hutch_target(&ep.display_host);
            let probe_url = if is_hutch {
                ep.url.clone()
            } else {
                append_cache_buster(&ep.url, epoch_nanos())
            };
            let referer = if ep.source == "Fast.com" {
                "https://fast.com/"
            } else if ep.source == "Ookla" || ep.source == "Speedtest" {
                "https://www.speedtest.net/"
            } else {
                ""
            };
            let accept = if is_hutch {
                "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
            } else {
                "*/*"
            };
            let range = if is_hutch { None } else { Some(4096) };
            match http_get(
                &probe_url,
                tls_config,
                cell_candidates,
                referer,
                accept,
                range,
                4096,
                Duration::from_secs(4),
            ) {
                Ok((r, _)) if is_keepalive_status_ok(r.status_code, is_custom) => {
                    scored.push((r.ttfb_ms, ep))
                }
                _ => others.push(ep),
            }
        } else {
            others.push(ep);
        }
    }
    scored.sort_by_key(|(ms, _)| *ms);
    let mut final_list: Vec<Endpoint> = scored.into_iter().map(|(_, ep)| ep).collect();
    final_list.extend(others);
    final_list
}

fn is_keepalive_status_ok(status_code: u16, is_custom: bool) -> bool {
    (200..=399).contains(&status_code) || (is_custom && matches!(status_code, 403 | 405))
}

fn execute_pulse(
    ep: &Endpoint,
    pulse_bytes: usize,
    tls_config: &Arc<ClientConfig>,
    candidates: &[CellCandidate],
) -> Result<(u64, u64, f64, u16, String), String> {
    let is_custom = ep.source == "Custom";
    let is_hutch = is_hutch_target(&ep.url) || is_hutch_target(&ep.display_host);
    let referer = if ep.source == "Fast.com" {
        "https://fast.com/"
    } else if ep.source == "Ookla" || ep.source == "Speedtest" {
        "https://www.speedtest.net/"
    } else {
        ""
    };

    let attempt = |url: &str, clean_browser_get: bool| -> io::Result<(HttpResult, String)> {
        let req_url = if clean_browser_get {
            url.to_string()
        } else {
            append_cache_buster(url, epoch_nanos())
        };
        let req_referer = if clean_browser_get { "" } else { referer };
        let req_accept = if clean_browser_get {
            "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
        } else {
            "*/*"
        };
        let req_range = if clean_browser_get {
            None
        } else {
            Some(pulse_bytes)
        };
        http_get(
            &req_url,
            tls_config,
            candidates,
            req_referer,
            req_accept,
            req_range,
            pulse_bytes,
            Duration::from_secs(8),
        )
    };

    let (mut res, mut used_iface) = match attempt(&ep.url, is_hutch) {
        Ok(ok) => ok,
        Err(err)
            if ep.source == "Ookla"
                && ep.url.starts_with("https://")
                && (err.to_string().contains("TLS:") || err.kind() == io::ErrorKind::InvalidData) =>
        {
            let http_url = ep.url.replacen("https://", "http://", 1);
            attempt(&http_url, false).map_err(|e| format!("{}", e))?
        }
        Err(err) => return Err(format!("{}", err)),
    };

    // If a WAF/Cloudflare returns 403 on a Range + cache-buster request, retry once with a plain browser GET.
    if res.status_code == 403 && !is_hutch {
        if let Ok((retry_res, retry_iface)) = attempt(&ep.url, true) {
            res = retry_res;
            used_iface = retry_iface;
        }
    }

    if !is_keepalive_status_ok(res.status_code, is_custom) {
        return Err(format!("HTTP {} from {}", res.status_code, ep.display_host));
    }

    let bytes = res.body.len() as u64;
    let mbps = if bytes >= 1024 && (200..=399).contains(&res.status_code) {
        let dl_ms = res.total_ms.saturating_sub(res.ttfb_ms).max(15);
        let div_ms = if bytes >= 32 * 1024 {
            dl_ms
        } else {
            res.total_ms.max(1)
        };
        (bytes as f64 * 8.0) / (div_ms as f64 * 1000.0)
    } else {
        -1.0
    };
    Ok((res.ttfb_ms, bytes, mbps, res.status_code, used_iface))
}

fn format_speed(mbps: f64) -> String {
    if mbps <= 0.0 {
        "—".to_string()
    } else if mbps >= 1.0 {
        format!("{:.1} Mbps", mbps)
    } else {
        format!("{:.0} Kbps", mbps * 1000.0)
    }
}

fn format_bytes(b: u64) -> String {
    if b >= 1024 * 1024 {
        format!("{:.1} MB", b as f64 / (1024.0 * 1024.0))
    } else if b >= 1024 {
        format!("{} KB", b / 1024)
    } else {
        format!("{} B", b)
    }
}

fn is_hutch_target(target: &str) -> bool {
    let trimmed = target.trim();
    if trimmed.is_empty() {
        return false;
    }
    let host = parse_url(trimmed)
        .map(|p| p.host)
        .unwrap_or_else(|| {
            trimmed
                .split('/')
                .next()
                .unwrap_or("")
                .split(':')
                .next()
                .unwrap_or("")
                .to_string()
        });
    let lower = host.trim_end_matches('.').to_ascii_lowercase();
    lower == "oneapp.hutch.lk" || lower.ends_with(".hutch.lk")
}

fn effective_interval_sec(cfg: &Config) -> u64 {
    let base = cfg.interval_sec.clamp(3, 600);
    if cfg.screen_interactive || !cfg.screen_off_backoff {
        base
    } else {
        base.max(SCREEN_OFF_INTERVAL_SEC)
    }
}

/// Time between two pulses. Repeated failures back off exponentially so a dead network or
/// server does not keep the modem awake.
fn next_pulse_delay(cfg: &Config, consecutive_failures: u32) -> Duration {
    let interval = effective_interval_sec(cfg);
    if consecutive_failures == 0 {
        return Duration::from_secs(interval);
    }
    let (first, cap) = if !cfg.screen_interactive && cfg.screen_off_backoff {
        (15u64, interval.max(600))
    } else {
        (4u64, interval.max(60))
    };
    let exponent = (consecutive_failures - 1).min(10);
    Duration::from_secs((first << exponent).min(cap))
}

struct SleepWatcher {
    wake_read_fd: libc::c_int,
    wake_write_fd: libc::c_int,
    inotify_fd: libc::c_int,
    netlink_fd: libc::c_int,
    config_file_name: String,
}

impl SleepWatcher {
    fn new(config_path: &str) -> Self {
        let mut wake_read_fd: libc::c_int = -1;
        let mut wake_write_fd: libc::c_int = -1;
        let mut fds = [0 as libc::c_int; 2];
        unsafe {
            if libc::pipe(fds.as_mut_ptr()) == 0 {
                wake_read_fd = fds[0];
                wake_write_fd = fds[1];
                for &fd in &[wake_read_fd, wake_write_fd] {
                    let fl = libc::fcntl(fd, libc::F_GETFL, 0);
                    if fl >= 0 {
                        libc::fcntl(fd, libc::F_SETFL, fl | libc::O_NONBLOCK);
                    }
                    let cl = libc::fcntl(fd, libc::F_GETFD, 0);
                    if cl >= 0 {
                        libc::fcntl(fd, libc::F_SETFD, cl | libc::FD_CLOEXEC);
                    }
                }
                WAKE_WRITE_FD.store(wake_write_fd, Ordering::Relaxed);
            }
        }

        let path = Path::new(config_path);
        let config_file_name = path
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("config.kv")
            .to_string();
        let watch_dir = path
            .parent()
            .filter(|p| !p.as_os_str().is_empty())
            .unwrap_or_else(|| Path::new("."));

        let mut inotify_fd: libc::c_int = -1;
        if let Some(dir_str) = watch_dir.to_str() {
            if let Ok(c_dir) = CString::new(dir_str) {
                unsafe {
                    let fd = libc::inotify_init1(libc::IN_NONBLOCK | libc::IN_CLOEXEC);
                    if fd >= 0 {
                        let mask = libc::IN_CLOSE_WRITE | libc::IN_MOVED_TO | libc::IN_CREATE;
                        let wd = libc::inotify_add_watch(fd, c_dir.as_ptr(), mask);
                        if wd >= 0 {
                            inotify_fd = fd;
                        } else {
                            libc::close(fd);
                        }
                    }
                }
            }
        }

        let mut netlink_fd: libc::c_int = -1;
        unsafe {
            let fd = libc::socket(
                libc::AF_NETLINK,
                libc::SOCK_RAW | libc::SOCK_NONBLOCK | libc::SOCK_CLOEXEC,
                libc::NETLINK_ROUTE,
            );
            if fd >= 0 {
                let mut addr: libc::sockaddr_nl = std::mem::zeroed();
                addr.nl_family = libc::AF_NETLINK as libc::sa_family_t;
                addr.nl_pid = 0;
                // Standard Linux ABI multicast group bitmasks from <linux/rtnetlink.h>.
                const RTMGRP_LINK: u32 = 1;
                const RTMGRP_IPV4_IFADDR: u32 = 0x10;
                const RTMGRP_IPV6_IFADDR: u32 = 0x100;
                addr.nl_groups = RTMGRP_LINK | RTMGRP_IPV4_IFADDR | RTMGRP_IPV6_IFADDR;
                let rc = libc::bind(
                    fd,
                    &addr as *const libc::sockaddr_nl as *const libc::sockaddr,
                    std::mem::size_of::<libc::sockaddr_nl>() as libc::socklen_t,
                );
                if rc == 0 {
                    netlink_fd = fd;
                } else {
                    libc::close(fd);
                }
            }
        }

        Self {
            wake_read_fd,
            wake_write_fd,
            inotify_fd,
            netlink_fd,
            config_file_name,
        }
    }

    fn drain_wake_pipe(&self) {
        if self.wake_read_fd < 0 {
            return;
        }
        let mut buf = [0u8; 64];
        loop {
            let n = unsafe {
                libc::read(
                    self.wake_read_fd,
                    buf.as_mut_ptr() as *mut libc::c_void,
                    buf.len(),
                )
            };
            if n <= 0 {
                break;
            }
        }
    }

    fn drain_netlink(&self) {
        if self.netlink_fd < 0 {
            return;
        }
        let mut buf = [0u8; 4096];
        loop {
            let n = unsafe {
                libc::recv(
                    self.netlink_fd,
                    buf.as_mut_ptr() as *mut libc::c_void,
                    buf.len(),
                    libc::MSG_DONTWAIT,
                )
            };
            if n <= 0 {
                break;
            }
        }
    }

    /// Drains pending inotify events and returns true if any event targeted config_file_name.
    fn drain_inotify_matching_config(&self) -> bool {
        if self.inotify_fd < 0 {
            return false;
        }
        let mut matched = false;
        let mut buf = [0u8; 4096];
        let header_size = std::mem::size_of::<libc::inotify_event>();
        loop {
            let n = unsafe {
                libc::read(
                    self.inotify_fd,
                    buf.as_mut_ptr() as *mut libc::c_void,
                    buf.len(),
                )
            };
            if n <= 0 {
                break;
            }
            let total = n as usize;
            let mut offset = 0usize;
            while offset + header_size <= total {
                let ev = unsafe {
                    std::ptr::read_unaligned(buf.as_ptr().add(offset) as *const libc::inotify_event)
                };
                let name_len = ev.len as usize;
                let name_start = offset + header_size;
                let name_end = (name_start + name_len).min(total);
                if name_len == 0 {
                    matched = true;
                } else {
                    let raw = &buf[name_start..name_end];
                    let end = raw.iter().position(|&b| b == 0).unwrap_or(raw.len());
                    if let Ok(name) = std::str::from_utf8(&raw[..end]) {
                        if name == self.config_file_name {
                            matched = true;
                        }
                    }
                }
                offset += header_size + name_len;
            }
        }
        matched
    }

    fn sleep_until_change(
        &self,
        config_path: &str,
        baseline: &Config,
        wait: Duration,
        wake_on_netlink: bool,
    ) {
        let infinite_standby = wake_on_netlink && self.netlink_fd >= 0 && self.inotify_fd >= 0;
        let deadline = Instant::now() + wait;
        while !STOP_FLAG.load(Ordering::SeqCst) {
            let wait_ms: libc::c_int = if infinite_standby {
                // True 0-wakeup standby on Wi-Fi / no cellular until signal, config write, or netlink event.
                -1
            } else {
                let now = Instant::now();
                if now >= deadline {
                    break;
                }
                let remaining_ms = deadline.duration_since(now).as_millis() + 1;
                if self.inotify_fd >= 0 {
                    remaining_ms.min(i32::MAX as u128) as libc::c_int
                } else {
                    remaining_ms.min(5_000) as libc::c_int
                }
            };

            let use_nl = wake_on_netlink && self.netlink_fd >= 0;
            let mut pfds = [
                libc::pollfd {
                    fd: self.wake_read_fd,
                    events: libc::POLLIN,
                    revents: 0,
                },
                libc::pollfd {
                    fd: self.inotify_fd,
                    events: libc::POLLIN,
                    revents: 0,
                },
                libc::pollfd {
                    fd: if use_nl { self.netlink_fd } else { -1 },
                    events: libc::POLLIN,
                    revents: 0,
                },
            ];
            let nfds = if use_nl {
                3
            } else if self.inotify_fd >= 0 {
                2
            } else {
                1
            };
            let prc = unsafe { libc::poll(pfds.as_mut_ptr(), nfds, wait_ms) };
            if STOP_FLAG.load(Ordering::SeqCst) {
                break;
            }
            if prc > 0 {
                if (pfds[0].revents & libc::POLLIN) != 0 {
                    self.drain_wake_pipe();
                    if STOP_FLAG.load(Ordering::SeqCst) {
                        break;
                    }
                }
                let config_touched = if self.inotify_fd >= 0 && (pfds[1].revents & libc::POLLIN) != 0
                {
                    self.drain_inotify_matching_config()
                } else {
                    false
                };
                if config_touched && config_requires_wakeup(config_path, baseline) {
                    break;
                }
                if use_nl && (pfds[2].revents & libc::POLLIN) != 0 {
                    self.drain_netlink();
                    break;
                }
            } else if self.inotify_fd < 0 && config_requires_wakeup(config_path, baseline) {
                break;
            }
        }
    }
}

impl Drop for SleepWatcher {
    fn drop(&mut self) {
        if self.wake_write_fd >= 0 {
            let _ = WAKE_WRITE_FD.compare_exchange(
                self.wake_write_fd,
                -1,
                Ordering::Relaxed,
                Ordering::Relaxed,
            );
            unsafe {
                libc::close(self.wake_write_fd);
            }
        }
        if self.wake_read_fd >= 0 {
            unsafe {
                libc::close(self.wake_read_fd);
            }
        }
        if self.inotify_fd >= 0 {
            unsafe {
                libc::close(self.inotify_fd);
            }
        }
        if self.netlink_fd >= 0 {
            unsafe {
                libc::close(self.netlink_fd);
            }
        }
    }
}

fn config_requires_wakeup(config_path: &str, baseline: &Config) -> bool {
    let Some(c) = load_config(config_path) else {
        return false;
    };
    !c.enabled
        || c.pulse_nonce != baseline.pulse_nonce
        || c.mode != baseline.mode
        || c.custom_target != baseline.custom_target
        || c.pulse_bytes != baseline.pulse_bytes
        || c.interval_sec != baseline.interval_sec
        || c.cellular_only != baseline.cellular_only
        || c.screen_off_backoff != baseline.screen_off_backoff
        || c.screen_interactive != baseline.screen_interactive
        || c.dns_servers != baseline.dns_servers
}

fn main() {
    let args: Vec<String> = env::args().collect();
    let mut config_path = String::from("/data/local/tmp/asterisk_keepalive.conf");
    let mut status_path = String::from("/data/local/tmp/asterisk_keepalive.status.json");
    let mut pid_path = String::from("/data/local/tmp/asterisk_keepalive.pid");
    let mut pulse_once = false;

    let mut i = 1;
    while i < args.len() {
        match args[i].as_str() {
            "--config" if i + 1 < args.len() => {
                config_path = args[i + 1].clone();
                i += 2;
            }
            "--status" if i + 1 < args.len() => {
                status_path = args[i + 1].clone();
                i += 2;
            }
            "--pid" if i + 1 < args.len() => {
                pid_path = args[i + 1].clone();
                i += 2;
            }
            "--pulse-once" => {
                pulse_once = true;
                i += 1;
            }
            _ => i += 1,
        }
    }

    let watcher = SleepWatcher::new(&config_path);
    unsafe {
        libc::signal(libc::SIGTERM, handle_signal as *const () as usize);
        libc::signal(libc::SIGINT, handle_signal as *const () as usize);
    }

    let tls_config = build_tls_config();
    set_runtime_tls_config(&tls_config);

    if pulse_once {
        let cfg = load_config(&config_path).unwrap_or_default();
        set_runtime_dns_servers(&cfg.dns_servers);
        let (cell_candidates, _) = detect_cellular_candidates();
        let eps = resolve_endpoints(&cfg, &tls_config, &cell_candidates);
        if let Some(ep) = eps.first() {
            match execute_pulse(ep, cfg.pulse_bytes, &tls_config, &cell_candidates) {
                Ok((ms, bytes, mbps, code, used_iface)) => {
                    println!(
                        "{{\"ok\":true,\"host\":\"{}\",\"latency_ms\":{},\"bytes\":{},\"speed_mbps\":{:.2},\"http_code\":{},\"iface\":\"{}\"}}",
                        json_escape(&ep.display_host),
                        ms,
                        bytes,
                        mbps,
                        code,
                        json_escape(&used_iface)
                    );
                }
                Err(e) => {
                    println!(
                        "{{\"ok\":false,\"host\":\"{}\",\"error\":\"{}\"}}",
                        json_escape(&ep.display_host),
                        json_escape(&e)
                    );
                }
            }
        } else {
            println!("{{\"ok\":false,\"error\":\"no endpoints\"}}");
        }
        return;
    }

    write_atomic(&pid_path, &format!("{}\n", std::process::id()));

    let mut status = StatusSnapshot::new();
    let mut cfg = load_config(&config_path).unwrap_or_default();
    set_runtime_dns_servers(&cfg.dns_servers);
    let mut last_nonce = cfg.pulse_nonce;
    let mut endpoints: Vec<Endpoint> = Vec::new();
    let mut cursor = 0usize;
    let mut last_resolve: Option<Instant> = None;
    let mut pulse_client = ReusablePulseClient::new();
    let mut last_cell_bytes: Option<u64> = read_cellular_total_bytes();
    let mut force_next_pulse = true;
    let mut last_attempt = Instant::now();
    let mut consecutive_failures = 0u32;
    let mut last_standby_net = String::new();

    status.push_log("Rust Keep-Alive daemon started".to_string());
    write_atomic(&status_path, &status.to_json());

    while !STOP_FLAG.load(Ordering::SeqCst) {
        if let Some(next_cfg) = load_config(&config_path) {
            let needs_reset = next_cfg.mode != cfg.mode
                || next_cfg.custom_target != cfg.custom_target
                || next_cfg.pulse_bytes != cfg.pulse_bytes
                || next_cfg.pulse_nonce != last_nonce
                || next_cfg.dns_servers != cfg.dns_servers;
            last_nonce = next_cfg.pulse_nonce;
            set_runtime_dns_servers(&next_cfg.dns_servers);
            cfg = next_cfg;
            if needs_reset {
                endpoints.clear();
                cursor = 0;
                last_resolve = None;
                pulse_client.clear();
                force_next_pulse = true;
                consecutive_failures = 0;
            }
        }

        if !cfg.enabled {
            break;
        }

        let (cell_candidates, wifi_up) = detect_cellular_candidates();
        if cfg.cellular_only && (cell_candidates.is_empty() || wifi_up) {
            let net_label = if wifi_up { "Wi-Fi" } else { "No Cellular" };
            pulse_client.clear();
            last_cell_bytes = None;
            force_next_pulse = true;
            consecutive_failures = 0;
            if last_standby_net != net_label || status.method != "Rust Standby" {
                last_standby_net = net_label.to_string();
                status.running = true;
                status.waiting_cellular = true;
                status.network = net_label.to_string();
                status.iface = String::new();
                status.method = String::from("Rust Standby");
                write_atomic(&status_path, &status.to_json());
            }
            let standby_sec = if cfg.screen_interactive { 30 } else { 60 };
            watcher.sleep_until_change(&config_path, &cfg, Duration::from_secs(standby_sec), true);
            continue;
        }
        last_standby_net.clear();

        // Screen toggles and other config writes also end the sleep: only pulse once one is due.
        let forced = force_next_pulse;
        if !forced {
            let wait = next_pulse_delay(&cfg, consecutive_failures);
            let remaining = wait.saturating_sub(last_attempt.elapsed());
            if !remaining.is_zero() {
                watcher.sleep_until_change(&config_path, &cfg, remaining, false);
                continue;
            }
        }
        force_next_pulse = false;
        last_attempt = Instant::now();

        let primary_iface = cell_candidates
            .first()
            .map(|c| c.name.clone())
            .unwrap_or_default();
        status.network = if !cell_candidates.is_empty() {
            String::from("Mobile Data")
        } else if wifi_up {
            String::from("Wi-Fi")
        } else {
            String::from("Active Net")
        };
        status.iface = primary_iface.clone();
        status.waiting_cellular = false;

        let effective_interval = effective_interval_sec(&cfg);
        let reuse_socket = effective_interval <= KEEP_ALIVE_REUSE_MAX_INTERVAL_SEC;
        if !reuse_socket {
            pulse_client.clear();
        }

        // Skip redundant keep-alive pulses when real cellular traffic already kept the bearer warm.
        if !forced && consecutive_failures == 0 && !cell_candidates.is_empty() {
            let curr_cell_bytes = read_cellular_total_bytes();
            if should_skip_pulse_for_active_traffic(
                last_cell_bytes,
                curr_cell_bytes,
                ACTIVE_TRAFFIC_SKIP_BYTES,
            ) {
                last_cell_bytes = curr_cell_bytes;
                if status.method != "Rust Skip (Active)" {
                    status.method = String::from("Rust Skip (Active)");
                    status.error.clear();
                    write_atomic(&status_path, &status.to_json());
                }
                continue;
            }
        }

        let should_resolve = endpoints.is_empty()
            || last_resolve
                .map(|t| t.elapsed() >= Duration::from_secs(RESOLVE_TTL_SECS))
                .unwrap_or(true);
        if should_resolve {
            status.method = String::from("Rust Resolving...");
            write_atomic(&status_path, &status.to_json());
            endpoints = resolve_endpoints(&cfg, &tls_config, &cell_candidates);
            cursor = 0;
            last_resolve = Some(Instant::now());
        }

        let Some(ep) = endpoints.get(cursor).cloned() else {
            status.error = String::from("No live Speedtest/Fast.com servers found");
            status.method = String::from("Rust No Endpoints");
            write_atomic(&status_path, &status.to_json());
            consecutive_failures = consecutive_failures.saturating_add(1);
            last_attempt = Instant::now();
            continue;
        };

        let scheme_label = if ep.url.starts_with("https://") {
            "HTTPS"
        } else {
            "HTTP"
        };

        match pulse_client.execute(&ep, cfg.pulse_bytes, reuse_socket, &tls_config, &cell_candidates) {
            Ok((rtt_ms, bytes, mbps, code, used_iface, reused)) => {
                status.ping_count += 1;
                status.active_host = ep.display_host.clone();
                status.active_url = ep.url.clone();
                status.latency_ms = rtt_ms as i64;
                status.speed_mbps = mbps;
                status.bytes = bytes;
                status.http_code = code;
                status.iface = used_iface.clone();
                let reuse_tag = if reused { " Reused" } else { "" };
                let waf_tag = if code == 403 || code == 405 { " WAF" } else { "" };
                status.method = format!(
                    "Rust {} {}{}{} [{}]",
                    ep.source, scheme_label, waf_tag, reuse_tag, used_iface
                );
                status.last_success_ms = epoch_ms();
                status.error.clear();
                status.push_log(format!(
                    "✓ {} [{}]{} · {}ms · {} ({})",
                    ep.display_host,
                    used_iface,
                    reuse_tag,
                    rtt_ms,
                    format_bytes(bytes),
                    format_speed(mbps)
                ));
                write_atomic(&status_path, &status.to_json());
                last_cell_bytes = read_cellular_total_bytes();
                consecutive_failures = 0;
            }
            Err(err) => {
                status.active_host = ep.display_host.clone();
                status.active_url = ep.url.clone();
                status.latency_ms = -1;
                status.speed_mbps = -1.0;
                status.bytes = 0;
                status.http_code = 0;
                status.method = format!("Rust {} Failover", ep.source);
                status.error = err.clone();
                status.push_log(format!("✕ {} · {}", ep.display_host, err));
                if cursor + 1 < endpoints.len() {
                    cursor += 1;
                } else {
                    endpoints.clear();
                    cursor = 0;
                    last_resolve = None;
                }
                write_atomic(&status_path, &status.to_json());
                last_cell_bytes = read_cellular_total_bytes();
                consecutive_failures = consecutive_failures.saturating_add(1);
            }
        }
        last_attempt = Instant::now();
    }

    status.running = false;
    status.network = String::from("Stopped");
    status.method = String::from("Rust Stopped");
    write_atomic(&status_path, &status.to_json());
    let _ = fs::remove_file(&pid_path);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_config_and_clamps_bounds() {
        let cfg = parse_config_str(
            "enabled=1\nmode=2\npulse_bytes=9999999\ninterval_sec=1\ncustom_target=fast.com\ncellular_only=0\nscreen_off_backoff=1\nscreen_interactive=0\npulse_nonce=42\n",
        );
        assert!(cfg.enabled);
        assert_eq!(cfg.mode, 2);
        assert_eq!(cfg.pulse_bytes, 512 * 1024);
        assert_eq!(cfg.interval_sec, 3);
        assert_eq!(cfg.custom_target, "fast.com");
        assert!(!cfg.cellular_only);
        assert!(cfg.screen_off_backoff);
        assert!(!cfg.screen_interactive);
        assert_eq!(cfg.pulse_nonce, 42);
        assert_eq!(effective_interval_sec(&cfg), 300);
    }

    #[test]
    fn hutch_target_uses_5min_screen_off_backoff() {
        assert!(is_hutch_target("https://oneapp.hutch.lk/"));
        assert!(is_hutch_target("oneapp.hutch.lk"));
        assert!(!is_hutch_target("fast.com"));

        let mut cfg = Config {
            enabled: true,
            mode: 3,
            custom_target: "https://oneapp.hutch.lk/".into(),
            interval_sec: 5,
            screen_off_backoff: true,
            screen_interactive: false,
            ..Config::default()
        };
        assert_eq!(effective_interval_sec(&cfg), 300);

        cfg.screen_interactive = true;
        assert_eq!(effective_interval_sec(&cfg), 5);

        cfg.screen_interactive = false;
        cfg.screen_off_backoff = false;
        assert_eq!(effective_interval_sec(&cfg), 5);

        cfg.screen_off_backoff = true;
        cfg.interval_sec = 420;
        assert_eq!(effective_interval_sec(&cfg), 420);

        cfg.mode = 0;
        cfg.interval_sec = 5;
        assert_eq!(effective_interval_sec(&cfg), 300);
    }

    #[test]
    fn parses_urls_with_ports_and_paths() {
        let p = parse_url("https://cmb1.ooklaserver.net:8080/download?size=65536").unwrap();
        assert_eq!(p.scheme, "https");
        assert_eq!(p.host, "cmb1.ooklaserver.net");
        assert_eq!(p.port, 8080);
        assert_eq!(p.path_and_query, "/download?size=65536");
        assert_eq!(host_header(&p), "cmb1.ooklaserver.net:8080");
    }

    #[test]
    fn parses_ookla_json_and_xml_and_fast_json() {
        let json = r#"[{"host":"cmb1.ooklaserver.net:8080","https_functional":1},{"host":"slt.lk:8080","https_functional":0}]"#;
        let eps = extract_speedtest_endpoints_from_json(json, 65536);
        assert_eq!(eps.len(), 2);
        assert_eq!(eps[0].url, "https://cmb1.ooklaserver.net:8080/download?size=65536");
        assert_eq!(eps[1].url, "http://slt.lk:8080/download?size=65536");

        let xml = r#"<server host="dialog.lk:8080" /><server host="dialog.lk:8080" />"#;
        let xeps = extract_speedtest_endpoints_from_xml(xml, 1024);
        assert_eq!(xeps.len(), 1);
        assert_eq!(xeps[0].url, "http://dialog.lk:8080/speedtest/latency.txt");

        let fjson = r#"{"targets":[{"url":"https:\/\/ipv4-c001.1.oca.nflxvideo.net\/speedtest?e=1"},{"url":"https://bad.example/x"}]}"#;
        let feps = extract_fast_endpoints_from_json(fjson);
        assert_eq!(feps.len(), 1);
        assert_eq!(feps[0].display_host, "ipv4-c001.1.oca.nflxvideo.net");
    }

    #[test]
    fn decodes_chunked_body_and_escapes_json() {
        let body = decode_chunked(b"4\r\nWiki\r\n5\r\npedia\r\n0\r\n\r\n");
        assert_eq!(body, b"Wikipedia");
        assert_eq!(json_escape("a\"b\\c\nd"), "a\\\"b\\\\c\\nd");
    }

    #[test]
    fn parses_default_route_and_filters_link_local_ips() {
        let table = "Iface\tDestination\tGateway\tFlags\tRefCnt\tUse\tMetric\tMask\tMTU\tWindow\tIRTT\n\
wlan0\t00000000\t0101A8C0\t0003\t0\t0\t0\t00000000\t0\t0\t0\n\
rmnet_data2\t00000000\t0100000A\t0003\t0\t0\t0\t00000000\t0\t0\t0\n\
rmnet_data0\t0000000A\t00000000\t0001\t0\t0\t0\t000000FF\t0\t0\t0\n\
v4-rmnet_data1\t00000000\t00000000\t0001\t0\t0\t0\t00000000\t0\t0\t0\n";
        assert_eq!(
            parse_default_route_ifaces(table),
            vec!["rmnet_data2", "v4-rmnet_data1"]
        );

        assert!(is_usable_ipv4([10, 20, 30, 40]));
        assert!(!is_usable_ipv4([127, 0, 0, 1]));
        assert!(!is_usable_ipv4([169, 254, 1, 2]));
        assert!(!is_usable_ipv4([0, 0, 0, 0]));

        assert!(!is_global_ipv6([0xfe, 0x80, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1]));
        assert!(!is_global_ipv6([0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1]));
        assert!(is_global_ipv6([0x24, 0x02, 0xd0, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1]));
    }

    #[test]
    fn ranks_default_route_and_ipv4_ahead_of_ipv6_only_ims() {
        let mut list = vec![
            CellCandidate {
                name: "rmnet_data0".into(),
                has_ipv4: false,
                has_global_ipv6: true,
                is_default_route: false,
            },
            CellCandidate {
                name: "rmnet_data1".into(),
                has_ipv4: true,
                has_global_ipv6: true,
                is_default_route: false,
            },
            CellCandidate {
                name: "v4-rmnet_data2".into(),
                has_ipv4: true,
                has_global_ipv6: false,
                is_default_route: true,
            },
        ];
        list.sort_by(|a, b| cell_candidate_rank(a).cmp(&cell_candidate_rank(b)));
        assert_eq!(list[0].name, "v4-rmnet_data2");
        assert_eq!(list[1].name, "rmnet_data1");
        assert_eq!(list[2].name, "rmnet_data0");
    }

    #[test]
    fn filters_sinkhole_and_loopback_ips() {
        assert!(is_sinkhole_ip(&"0.0.0.0".parse().unwrap()));
        assert!(is_sinkhole_ip(&"127.0.0.1".parse().unwrap()));
        assert!(is_sinkhole_ip(&"::".parse().unwrap()));
        assert!(is_sinkhole_ip(&"::1".parse().unwrap()));
        assert!(is_sinkhole_ip(&"::ffff:0.0.0.0".parse().unwrap()));
        assert!(is_sinkhole_ip(&"::ffff:127.0.0.1".parse().unwrap()));
        assert!(!is_sinkhole_ip(&"45.121.90.9".parse().unwrap()));
        assert!(!is_sinkhole_ip(&"2405:6b00::1".parse().unwrap()));

        let filtered = filter_non_sinkhole_addrs(vec![
            "0.0.0.0:443".parse().unwrap(),
            "127.0.0.1:443".parse().unwrap(),
            "45.121.90.9:443".parse().unwrap(),
            "45.121.90.9:443".parse().unwrap(),
        ]);
        assert_eq!(filtered, vec!["45.121.90.9:443".parse().unwrap()]);
    }

    #[test]
    fn encodes_and_parses_dns_a_and_aaaa_with_compression() {
        let q = encode_dns_query("oneapp.hutch.lk", DNS_TYPE_A, 0x1234).unwrap();
        assert_eq!(&q[0..2], &[0x12, 0x34]);
        assert_eq!(&q[2..4], &[0x01, 0x00]);
        assert_eq!(&q[q.len() - 4..], &[0x00, 0x01, 0x00, 0x01]);

        // Build DNS response mirroring the query + 2 answers (sinkhole 0.0.0.0 + real 45.121.90.9)
        let mut resp = q.clone();
        resp[2] = 0x81; // QR=1, RD=1
        resp[3] = 0x80; // RA=1, RCODE=0
        resp[6] = 0x00;
        resp[7] = 0x02; // ANCOUNT=2
        // Answer 1: pointer 0xC00C, type A, class IN, TTL=60, rdlen=4, 0.0.0.0 (sinkhole -> dropped)
        resp.extend_from_slice(&[0xC0, 0x0C, 0x00, 0x01, 0x00, 0x01, 0, 0, 0, 60, 0, 4, 0, 0, 0, 0]);
        // Answer 2: pointer 0xC00C, type A, class IN, TTL=60, rdlen=4, 45.121.90.9
        resp.extend_from_slice(&[0xC0, 0x0C, 0x00, 0x01, 0x00, 0x01, 0, 0, 0, 60, 0, 4, 45, 121, 90, 9]);
        assert_eq!(
            parse_dns_response(&resp, 0x1234, 443),
            vec!["45.121.90.9:443".parse().unwrap()]
        );
        assert!(parse_dns_response(&resp, 0x9999, 443).is_empty());

        // AAAA response
        let q6 = encode_dns_query("fast.com", DNS_TYPE_AAAA, 0xABCD).unwrap();
        let mut r6 = q6.clone();
        r6[2] = 0x81;
        r6[3] = 0x80;
        r6[7] = 0x01;
        r6.extend_from_slice(&[0xC0, 0x0C, 0x00, 28, 0x00, 0x01, 0, 0, 0, 60, 0, 16]);
        r6.extend_from_slice(&[0x24, 0x05, 0x6b, 0x00, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1]);
        assert_eq!(
            parse_dns_response(&r6, 0xABCD, 443),
            vec!["[2405:6b00::1]:443".parse().unwrap()]
        );
    }

    #[test]
    fn parses_doh_json_and_filters_sinkholes() {
        let json = r#"{"Status":0,"Answer":[{"name":"speedtest.net.","type":5,"data":"www.speedtest.net."},{"name":"www.speedtest.net.","type":1,"data":"0.0.0.0"},{"name":"www.speedtest.net.","type":1,"data":"151.101.66.219"}]}"#;
        assert_eq!(
            parse_doh_json_ips(json, 443),
            vec!["151.101.66.219:443".parse().unwrap()]
        );
    }

    #[test]
    fn parses_dns_servers_from_config_filtering_invalid_and_loopback() {
        let cfg = parse_config_str("enabled=1\ndns_servers=10.10.10.1,127.0.0.1,bad,2405:6b00::53,0.0.0.0\n");
        assert_eq!(
            cfg.dns_servers,
            vec![
                "10.10.10.1".parse::<IpAddr>().unwrap(),
                "2405:6b00::53".parse::<IpAddr>().unwrap(),
            ]
        );
    }

    #[test]
    fn accepts_waf_403_only_for_custom_endpoints() {
        assert!(is_keepalive_status_ok(200, false));
        assert!(is_keepalive_status_ok(206, true));
        assert!(is_keepalive_status_ok(403, true));
        assert!(is_keepalive_status_ok(405, true));
        assert!(!is_keepalive_status_ok(403, false));
        assert!(!is_keepalive_status_ok(500, true));
        assert!(!is_keepalive_status_ok(404, true));
    }

    #[test]
    fn parses_cellular_total_bytes_excludes_vpn_clat_wifi_ims() {
        let sample = "\
Inter-|   Receive                                                |  Transmit
 face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
    lo: 99999 10 0 0 0 0 0 0 99999 10 0 0 0 0 0 0
  tun0: 88888 10 0 0 0 0 0 0 44444 10 0 0 0 0 0 0
 wlan0: 77777 10 0 0 0 0 0 0 33333 10 0 0 0 0 0 0
v4-rmnet_data0: 66666 10 0 0 0 0 0 0 22222 10 0 0 0 0 0 0
rmnet_r_ims00: 55555 10 0 0 0 0 0 0 11111 10 0 0 0 0 0 0
rmnet_data0: 10000 10 0 0 0 0 0 0 5000 10 0 0 0 0 0 0
ccmni1: 2000 5 0 0 0 0 0 0 1000 5 0 0 0 0 0 0
";
        assert_eq!(parse_cellular_total_bytes(sample), Some(18_000));
        assert_eq!(parse_cellular_total_bytes("lo: 1 0 0 0 0 0 0 0 2 0 0 0 0 0 0 0\n"), None);
    }

    #[test]
    fn skips_pulse_only_when_delta_exceeds_threshold() {
        assert!(!should_skip_pulse_for_active_traffic(None, Some(50_000), ACTIVE_TRAFFIC_SKIP_BYTES));
        assert!(!should_skip_pulse_for_active_traffic(Some(10_000), None, ACTIVE_TRAFFIC_SKIP_BYTES));
        assert!(!should_skip_pulse_for_active_traffic(Some(50_000), Some(10_000), ACTIVE_TRAFFIC_SKIP_BYTES));
        assert!(!should_skip_pulse_for_active_traffic(Some(10_000), Some(14_000), ACTIVE_TRAFFIC_SKIP_BYTES));
        assert!(should_skip_pulse_for_active_traffic(Some(10_000), Some(20_000), ACTIVE_TRAFFIC_SKIP_BYTES));
    }

    #[test]
    fn detects_complete_chunked_body_for_keep_alive_reuse() {
        assert!(has_complete_chunked_body(b"5\r\nhello\r\n0\r\n\r\n"));
        assert!(!has_complete_chunked_body(b"5\r\nhello\r\n"));
        assert!(!has_complete_chunked_body(b"5\r\nhel"));
        assert!(has_complete_chunked_body(b"0\r\n\r\n"));
    }

    #[test]
    fn reusable_pulse_client_reuses_persistent_http_socket() {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            let mut buf = [0u8; 2048];
            for _ in 0..2 {
                let n = stream.read(&mut buf).unwrap();
                assert!(n > 0);
                let resp = b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: keep-alive\r\n\r\nok";
                stream.write_all(resp).unwrap();
                stream.flush().unwrap();
            }
        });

        let tcp = TcpStream::connect(("127.0.0.1", port)).unwrap();
        let mut client = ReusablePulseClient {
            slot: Some(CachedPulseConn {
                scheme: String::from("http"),
                host: String::from("example.test"),
                port,
                used_iface: String::from("lo"),
                last_used: Instant::now(),
                stream: PulseStream::Plain(tcp),
            }),
            head_rejected_url: None,
        };
        let tls = build_tls_config();
        let ep = Endpoint {
            url: format!("http://example.test:{}/", port),
            display_host: String::from("example.test"),
            source: "Custom",
        };
        // Both calls reuse the pre-connected socket (never calling connect/DNS).
        let r1 = client.execute(&ep, 4096, true, &tls, &[]).unwrap();
        let r2 = client.execute(&ep, 4096, true, &tls, &[]).unwrap();
        assert!(r1.5);
        assert!(r2.5);
        assert_eq!(r1.1, 2);
        assert_eq!(r2.1, 2);
        assert!(client.slot.is_some());
        server.join().unwrap();
    }

    #[test]
    fn malformed_chunk_sizes_do_not_overflow() {
        let huge = b"ffffffffffffffff\r\nhello\r\n0\r\n\r\n";
        assert!(!has_complete_chunked_body(huge));
        assert!(decode_chunked(huge).len() <= huge.len());
        let after_valid = b"2\r\nok\r\nfffffffffffffffe\r\nx";
        assert!(!has_complete_chunked_body(after_valid));
        assert!(decode_chunked(after_valid).starts_with(b"ok"));
    }

    #[test]
    fn parse_url_accepts_non_ascii_input_without_panicking() {
        assert!(parse_url("abcdef\u{0DBD}\u{0D82}\u{0D9A}\u{0DCF}").is_none());
        assert!(parse_url("abcde\u{1F600}\u{1F600}").is_none());
        assert!(!is_hutch_target("abcdef\u{0DBD}\u{0D82}\u{0D9A}\u{0DCF}"));
        assert_eq!(parse_url("HTTPS://Example.test/x").unwrap().scheme, "https");
    }

    #[test]
    fn failures_back_off_exponentially_and_reset_to_interval() {
        let mut cfg = Config {
            interval_sec: 15,
            ..Config::default()
        };
        let secs = |cfg: &Config, n: u32| next_pulse_delay(cfg, n).as_secs();
        assert_eq!(secs(&cfg, 0), 15);
        assert_eq!(
            (1..=6).map(|n| secs(&cfg, n)).collect::<Vec<_>>(),
            [4, 8, 16, 32, 60, 60]
        );
        assert_eq!(secs(&cfg, u32::MAX), 60);
        cfg.interval_sec = 120;
        assert_eq!(secs(&cfg, 20), 120);
        cfg.screen_interactive = false;
        assert_eq!(secs(&cfg, 0), 300);
        assert_eq!(secs(&cfg, 1), 15);
        assert_eq!(secs(&cfg, 20), 600);
    }

    /// Serves `responses` over one keep-alive connection and returns the request methods seen.
    fn serve_once(
        responses: Vec<&'static [u8]>,
    ) -> (u16, std::thread::JoinHandle<Vec<String>>) {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let port = listener.local_addr().unwrap().port();
        let server = std::thread::spawn(move || {
            let (mut stream, _) = listener.accept().unwrap();
            let mut buf = [0u8; 4096];
            let mut methods = Vec::new();
            for response in responses {
                let n = stream.read(&mut buf).unwrap();
                let text = String::from_utf8_lossy(&buf[..n]).to_string();
                methods.push(text.split(' ').next().unwrap().to_string());
                stream.write_all(response).unwrap();
            }
            methods
        });
        (port, server)
    }

    fn client_connected_to(port: u16) -> (ReusablePulseClient, Endpoint) {
        let client = ReusablePulseClient {
            slot: Some(CachedPulseConn {
                scheme: String::from("http"),
                host: String::from("example.test"),
                port,
                used_iface: String::from("lo"),
                last_used: Instant::now(),
                stream: PulseStream::Plain(TcpStream::connect(("127.0.0.1", port)).unwrap()),
            }),
            head_rejected_url: None,
        };
        let ep = Endpoint {
            url: format!("http://example.test:{}/", port),
            display_host: String::from("example.test"),
            source: "Custom",
        };
        (client, ep)
    }

    #[test]
    fn small_custom_pulse_uses_head_and_reuses_socket_despite_large_page_or_redirect() {
        let (port, server) = serve_once(vec![
            b"HTTP/1.1 200 OK\r\nContent-Length: 900000\r\n\r\n",
            b"HTTP/1.1 302 Found\r\nLocation: /login\r\nContent-Length: 0\r\n\r\n",
        ]);
        let (mut client, ep) = client_connected_to(port);
        let tls = build_tls_config();
        for expected in [200, 302] {
            let r = client.execute(&ep, 1024, true, &tls, &[]).unwrap();
            assert_eq!(r.3, expected);
            assert!(r.5);
        }
        assert_eq!(server.join().unwrap(), ["HEAD", "HEAD"]);
    }

    #[test]
    fn falls_back_to_get_once_a_custom_target_refuses_head() {
        let (port, server) = serve_once(vec![
            b"HTTP/1.1 405 Method Not Allowed\r\nContent-Length: 0\r\n\r\n",
            b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok",
            b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok",
        ]);
        let (mut client, ep) = client_connected_to(port);
        let tls = build_tls_config();
        for _ in 0..2 {
            assert_eq!(client.execute(&ep, 1024, true, &tls, &[]).unwrap().3, 200);
        }
        assert_eq!(server.join().unwrap(), ["HEAD", "GET", "GET"]);
    }

    #[test]
    fn write_atomic_replaces_a_planted_symlink_instead_of_following_it() {
        let dir = env::temp_dir().join(format!("keepalive-test-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let victim = dir.join("victim");
        fs::write(&victim, "untouched").unwrap();
        let target = dir.join("status.json");
        std::os::unix::fs::symlink(&victim, dir.join("status.json.tmp")).unwrap();
        write_atomic(target.to_str().unwrap(), "{}");
        assert_eq!(fs::read_to_string(&victim).unwrap(), "untouched");
        assert_eq!(fs::read_to_string(&target).unwrap(), "{}");
        fs::remove_dir_all(&dir).unwrap();
    }
}
