#ifndef CMF_MEDIA_POLICY_H
#define CMF_MEDIA_POLICY_H

#include <cstdint>
#include <string>
#include <vector>

namespace cmf_media_policy {

constexpr std::size_t kServiceStateMaxBytes = 512;
constexpr std::size_t kMaxPackageBytes = 128;
constexpr std::size_t kMaxCameraFallbacks = 2;
constexpr std::int64_t kHeartbeatFreshMs = 15000;
constexpr std::int64_t kHandoffFreshMs = 1200;

enum class ParseStatus { VALID, INCOMPLETE, INVALID, OVERSIZED };

// Inert compatibility record only. Root camera-key execution is deferred; this type and
// the parser below cannot authorize or perform input.
struct CameraFallbackRequest {
    std::uint64_t sequence = 0;
    std::string action;
    std::string packageName;
    std::int64_t expiresElapsedMs = 0;
};

struct ServiceState {
    bool active = false;
    std::int64_t heartbeatEpochMs = 0;
    std::string packageName;
    std::int64_t focusElapsedMs = 0;
    bool hasHandoff = false;
    // Parsed for wire compatibility and intentionally ignored by the daemon.
    std::vector<CameraFallbackRequest> cameraFallbacks;
};

struct ParseResult {
    ParseStatus status = ParseStatus::INCOMPLETE;
    ServiceState state;
};

inline bool validPackage(const std::string& packageName) {
    if (packageName.empty() || packageName.size() > kMaxPackageBytes) return false;
    for (unsigned char c : packageName) {
        if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
              || (c >= '0' && c <= '9') || c == '.' || c == '_')) return false;
    }
    return true;
}

namespace detail {

inline bool parseUnsigned(const std::string& text, std::uint64_t& value) {
    if (text.empty()) return false;
    std::uint64_t next = 0;
    for (unsigned char c : text) {
        if (c < '0' || c > '9') return false;
        unsigned digit = c - '0';
        if (next > (UINT64_MAX - digit) / 10) return false;
        next = next * 10 + digit;
    }
    value = next;
    return true;
}

inline bool parseNonNegative(const std::string& text, std::int64_t& value) {
    std::uint64_t parsed = 0;
    if (!parseUnsigned(text, parsed) || parsed > static_cast<std::uint64_t>(INT64_MAX)) return false;
    value = static_cast<std::int64_t>(parsed);
    return true;
}

inline bool splitExactSpaces(const std::string& line, std::vector<std::string>& fields) {
    fields.clear();
    if (line.empty() || line.front() == ' ' || line.back() == ' ') return false;
    std::size_t start = 0;
    while (true) {
        std::size_t space = line.find(' ', start);
        fields.push_back(line.substr(start, space == std::string::npos
                                               ? std::string::npos : space - start));
        if (space == std::string::npos) break;
        if (space == start || line.find(' ', space + 1) == space + 1) return false;
        start = space + 1;
    }
    return true;
}

inline ParseResult invalid() {
    ParseResult result;
    result.status = ParseStatus::INVALID;
    return result;
}

inline ParseResult incomplete() {
    return ParseResult{};
}

// True only for prefixes that can still become a valid heartbeat/handoff record. A
// complete-looking legacy "1 <epoch>" remains VALID below because it is indistinguishable
// from a finished v21 heartbeat and must remain compatible.
inline bool heartbeatRecordPrefix(const std::string& data) {
    if (data == "0" || data == "0 ") return true;
    if (data == "1" || data == "1 ") return true;
    if (data.size() < 2 || data.compare(0, 2, "1 ") != 0
        || data.find('\n') != std::string::npos) return false;
    bool trailingSpace = data.back() == ' ';
    std::string trimmed = trailingSpace ? data.substr(0, data.size() - 1) : data;
    std::vector<std::string> fields;
    if (!splitExactSpaces(trimmed, fields) || fields.empty() || fields[0] != "1") return false;
    if (fields.size() == 1) return true;
    std::int64_t epoch = 0;
    if (!parseNonNegative(fields[1], epoch) || epoch <= 0) return false;
    if (fields.size() == 2) return trailingSpace;
    if (fields.size() == 3) {
        return fields[2] == "-" || validPackage(fields[2]);
    }
    if (fields.size() == 4) {
        std::int64_t focus = 0;
        return (fields[2] == "-" || validPackage(fields[2]))
                && parseNonNegative(fields[3], focus);
    }
    return false;
}

}  // namespace detail

// Only complete exact records are accepted. A fallback record must be newline-terminated;
// a read that ends in the middle of any later line is INCOMPLETE so the daemon can retain
// its last good state instead of executing or disabling from a partial write.
inline ParseResult parseServiceState(const std::string& bytes) {
    using detail::incomplete;
    using detail::invalid;
    if (bytes.size() > kServiceStateMaxBytes) {
        ParseResult result;
        result.status = ParseStatus::OVERSIZED;
        return result;
    }
    if (bytes.empty()) return incomplete();
    if (detail::heartbeatRecordPrefix(bytes)) return incomplete();
    std::string data = bytes;
    bool newlineTerminated = data.back() == '\n';
    if (newlineTerminated) data.pop_back();
    if (data.empty()) return incomplete();

    std::vector<std::string> lines;
    std::size_t start = 0;
    while (true) {
        std::size_t newline = data.find('\n', start);
        lines.push_back(data.substr(start, newline == std::string::npos
                                              ? std::string::npos : newline - start));
        if (newline == std::string::npos) break;
        start = newline + 1;
    }
    if (!newlineTerminated && lines.size() > 1) return incomplete();
    for (const std::string& line : lines) {
        if (line.empty() || line.find('\r') != std::string::npos) return invalid();
    }

    std::vector<std::string> first;
    if (!detail::splitExactSpaces(lines[0], first)) return invalid();
    if (first.size() == 2 && first[0] == "0" && first[1] == "0") {
        if (lines.size() != 1) return invalid();
        ParseResult result;
        result.status = ParseStatus::VALID;
        result.state.active = false;
        return result;
    }
    if (first.empty() || first[0] != "1") return invalid();
    if (first.size() == 1) return incomplete();
    if (first.size() != 2 && first.size() != 4) {
        // Three fields can only be a prefix of the four-field handoff record.
        if (first.size() == 3) {
            std::int64_t epoch = 0;
            if (detail::parseNonNegative(first[1], epoch) && epoch > 0
                && (first[2] == "-" || validPackage(first[2]))) return incomplete();
        }
        return invalid();
    }

    // The v22 writer newline-terminates four-field handoffs. Without that terminator a
    // read ending after the focus token may still be a truncated concurrent write.
    if (first.size() == 4 && !newlineTerminated) return incomplete();

    ServiceState state;
    state.active = true;
    if (!detail::parseNonNegative(first[1], state.heartbeatEpochMs)
        || state.heartbeatEpochMs <= 0) return invalid();
    if (first.size() == 4) {
        if (!detail::parseNonNegative(first[3], state.focusElapsedMs)) return invalid();
        if (first[2] != "-") {
            if (!validPackage(first[2])) return invalid();
            state.packageName = first[2];
            state.hasHandoff = true;
        }
    }

    for (std::size_t i = 1; i < lines.size(); ++i) {
        if (i > kMaxCameraFallbacks) return invalid();
        std::vector<std::string> fields;
        if (!detail::splitExactSpaces(lines[i], fields) || fields.size() != 5
            || fields[0] != "camera_fallback" || fields[2] != "shutter"
            || !validPackage(fields[3])) return invalid();
        CameraFallbackRequest request;
        if (!detail::parseUnsigned(fields[1], request.sequence) || request.sequence == 0
            || !detail::parseNonNegative(fields[4], request.expiresElapsedMs)
            || request.expiresElapsedMs <= 0) return invalid();
        request.action = fields[2];
        request.packageName = fields[3];
        state.cameraFallbacks.push_back(request);
    }

    ParseResult result;
    result.status = ParseStatus::VALID;
    result.state = state;
    return result;
}

inline bool heartbeatFresh(const ServiceState& state, std::int64_t nowEpochMs) {
    if (!state.active || state.heartbeatEpochMs <= 0 || nowEpochMs < state.heartbeatEpochMs) {
        return false;
    }
    return nowEpochMs - state.heartbeatEpochMs < kHeartbeatFreshMs;
}

inline bool handoffFresh(const ServiceState& state, std::int64_t nowElapsedMs) {
    if (!state.active || !state.hasHandoff || !validPackage(state.packageName)
        || state.focusElapsedMs < 0 || nowElapsedMs < state.focusElapsedMs) return false;
    return nowElapsedMs - state.focusElapsedMs < kHandoffFreshMs;
}

inline std::string selectForegroundPackage(const ServiceState& state,
                                           std::int64_t nowElapsedMs,
                                           const std::string& dumpsysPackage) {
    if (handoffFresh(state, nowElapsedMs)) return state.packageName;
    return validPackage(dumpsysPackage) ? dumpsysPackage : "";
}

// Inert equality helpers for compatibility tests; there is no authorization or executor.
inline bool sameFallbackRequest(const CameraFallbackRequest& a,
                                const CameraFallbackRequest& b) {
    return a.sequence == b.sequence && a.action == b.action
            && a.packageName == b.packageName
            && a.expiresElapsedMs == b.expiresElapsedMs;
}

inline bool containsExactFallback(const ServiceState& state,
                                  const CameraFallbackRequest& request) {
    for (const CameraFallbackRequest& current : state.cameraFallbacks) {
        if (sameFallbackRequest(current, request)) return true;
    }
    return false;
}

}  // namespace cmf_media_policy

#endif  // CMF_MEDIA_POLICY_H
