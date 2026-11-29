// CMF Buds media-key -> accessibility action daemon (v22)
#include <cstdio>
#include <cstring>
#include <cstdlib>
#include <csignal>
#include <ctime>
#include <atomic>
#include <algorithm>
#include <cctype>
#include <map>
#include <sstream>
#include <string>
#include <vector>
#include <thread>
#include <mutex>
#include <deque>
#include <chrono>
#include <condition_variable>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>
#include <fcntl.h>
#include <poll.h>
#include <errno.h>
#include <sys/file.h>
#include <sys/system_properties.h>

#include "cmf_media_policy.h"

static const char* PROP = "cmf.scroll.enabled";
static const char* FLAG_FILE = "/data/data/com.cmf.scroll/files/enabled";
static const char* ACTIVE_FILE = "/data/data/com.cmf.scroll/files/service_active";
static const char* SCOPE_FILE = "/data/data/com.cmf.scroll/files/scope.tsv";

// Root camera-key execution is deferred pending a future atomic handshake design.
// Legacy camera_fallback lines are parsed only as inert compatibility data.

std::atomic<bool> running{true};
static volatile sig_atomic_t stopRequested = 0;
std::mutex swipe_mtx;
std::condition_variable swipe_cv;
std::deque<int> swipe_queue;
std::atomic<unsigned long long> nextActionSeq{1};
std::mutex scope_mtx;
std::mutex scope_reload_mtx;
std::mutex service_mtx;
cmf_media_policy::ServiceState serviceState;
static int lastFocusValue = -1;

struct Actions {
    std::string rotateNext = "none";
    std::string rotatePrev = "none";
    std::string press = "none";
    std::string doublePress = "none";
    bool camera = false;
};

struct Scope {
    bool anyApp = false;
    Actions defaults;
    std::map<std::string, Actions> apps;
};

struct FileStamp {
    bool exists = false;
    dev_t device = 0;
    ino_t inode = 0;
    off_t size = 0;
    time_t seconds = 0;
    long nanoseconds = 0;
};

Scope activeScope;
std::string activePackage;
FileStamp loadedStamp;
bool hasLoadedStamp = false;

long long nowMs() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch()).count();
}

// Cross-process elapsed timestamps use the same boot clock as Android's
// SystemClock.elapsedRealtime(). Existing daemon debounce timing stays on nowMs().
static long long bootTimeMs() {
    struct timespec ts{};
    if (clock_gettime(CLOCK_BOOTTIME, &ts) != 0) return 0;
    return static_cast<long long>(ts.tv_sec) * 1000 + ts.tv_nsec / 1000000;
}

void handle_signal(int) { stopRequested = 1; }

static cmf_media_policy::ParseResult invalidServiceState() {
    cmf_media_policy::ParseResult result;
    result.status = cmf_media_policy::ParseStatus::INVALID;
    return result;
}

static cmf_media_policy::ParseResult readServiceStateFile() {
    int fd = open(ACTIVE_FILE, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return invalidServiceState();
    char buffer[cmf_media_policy::kServiceStateMaxBytes + 1];
    size_t used = 0;
    while (used < sizeof(buffer)) {
        ssize_t count = read(fd, buffer + used, sizeof(buffer) - used);
        if (count < 0) {
            if (errno == EINTR) continue;
            close(fd);
            return invalidServiceState();
        }
        if (count == 0) break;
        used += static_cast<size_t>(count);
    }
    close(fd);
    std::string bytes(buffer, used);
    if (bytes.size() > cmf_media_policy::kServiceStateMaxBytes) {
        cmf_media_policy::ParseResult oversized;
        oversized.status = cmf_media_policy::ParseStatus::OVERSIZED;
        return oversized;
    }
    return cmf_media_policy::parseServiceState(bytes);
}

static void refreshServiceState() {
    cmf_media_policy::ParseResult parsed = readServiceStateFile();
    std::lock_guard<std::mutex> lock(service_mtx);
    if (parsed.status == cmf_media_policy::ParseStatus::INCOMPLETE) {
        // A concurrent bounded write was observed mid-record. Keep the last good state;
        // do not extend its heartbeat or execute any fallback from the partial data.
        return;
    }
    if (parsed.status == cmf_media_policy::ParseStatus::VALID) {
        serviceState = parsed.state;
    } else {
        // Missing, malformed, or oversized state fails closed.
        serviceState = cmf_media_policy::ServiceState{};
    }
}

static cmf_media_policy::ServiceState serviceStateSnapshot() {
    std::lock_guard<std::mutex> lock(service_mtx);
    return serviceState;
}

static bool readActiveHeartbeat() {
    refreshServiceState();
    cmf_media_policy::ServiceState state = serviceStateSnapshot();
    long long now = static_cast<long long>(time(nullptr)) * 1000;
    return cmf_media_policy::heartbeatFresh(state, now);
}

// Fail closed: missing/read-only enabled file => OFF.
static void syncFlagFromApp() {
    char want = '0';
    FILE* f = fopen(FLAG_FILE, "r");
    if (f) {
        char b[8] = {0};
        if (fgets(b, sizeof(b), f) && b[0] == '1') want = '1';
        fclose(f);
    }
    // The heartbeat file can be observed mid-write or briefly unreadable. One bad read
    // used to force the property to 0 for a poll, and the rotation hook dropped every
    // detent that landed in that window. Require several consecutive stale polls.
    static int stalePolls = 0;
    if (want == '1' && !readActiveHeartbeat()) {
        if (++stalePolls >= 4) want = '0';
    } else {
        stalePolls = 0;
    }

    static char lastFlag = -1;
    char cur[PROP_VALUE_MAX] = {0};
    int n = __system_property_get(PROP, cur);
    if (want == lastFlag && n > 0 && cur[0] == want && cur[1] == 0) return;
    lastFlag = want;
    if (n <= 0 || cur[0] != want || cur[1] != 0) {
        char val[2] = {want, 0};
        if (__system_property_set(PROP, val) != 0) {
            system(want == '1'
                ? "/system/bin/setprop cmf.scroll.enabled 1"
                : "/system/bin/setprop cmf.scroll.enabled 0");
        }
    }
}

static bool featureEnabled() {
    char buf[PROP_VALUE_MAX] = {0};
    int n = __system_property_get(PROP, buf);
    return n > 0 && buf[0] == '1';
}

static void disarmHooks() {
    if (__system_property_set(PROP, "0") != 0)
        system("/system/bin/setprop cmf.scroll.enabled 0");
    if (__system_property_set("cmf.scroll.focus", "0") != 0)
        system("/system/bin/setprop cmf.scroll.focus 0");
}

static Actions defaultActions() {
    Actions a;
    a.rotateNext = "swipe_up";
    a.rotatePrev = "swipe_down";
    a.press = "swipe_up";
    a.doublePress = "swipe_down";
    return a;
}

static Scope compiledDefaults() {
    Scope scope;
    scope.defaults = defaultActions();
    scope.apps["com.instagram.android"] = scope.defaults;
    scope.apps["com.google.android.youtube"] = scope.defaults;
    scope.apps["com.google.android.apps.youtube.music"] = scope.defaults;
    scope.apps["com.zhiliaoapp.musically"] = scope.defaults;
    scope.apps["com.ss.android.ugc.trill"] = scope.defaults;
    return scope;
}

static bool validPackage(const std::string& pkg) {
    return cmf_media_policy::validPackage(pkg);
}

static bool validAction(const std::string& action) {
    static const char* actions[] = {
        "swipe_up", "swipe_down", "play_pause", "next_track", "prev_track",
        "back", "home", "recents", "lock_screen", "flashlight", "open_app",
        "shutter", "flip_camera", "tap_center", "double_tap_center",
        "zoom_in", "zoom_out", "none"
    };
    for (const char* a : actions) if (action == a) return true;
    return false;
}

static bool sameActions(const Actions& a, const Actions& b) {
    return a.rotateNext == b.rotateNext && a.rotatePrev == b.rotatePrev &&
           a.press == b.press && a.doublePress == b.doublePress && a.camera == b.camera;
}

static bool sameScope(const Scope& a, const Scope& b) {
    if (a.anyApp != b.anyApp || !sameActions(a.defaults, b.defaults) ||
        a.apps.size() != b.apps.size()) return false;
    auto ai = a.apps.begin();
    auto bi = b.apps.begin();
    for (; ai != a.apps.end(); ++ai, ++bi) {
        if (ai->first != bi->first || !sameActions(ai->second, bi->second)) return false;
    }
    return true;
}

static Scope loadScope(bool* ok) {
    Scope scope;
    scope.defaults = defaultActions();
    FILE* f = fopen(SCOPE_FILE, "r");
    if (!f) {
        fprintf(stderr, "SCOPE unable to read scope.tsv; using compiled defaults\n");
        *ok = false;
        return compiledDefaults();
    }

    const size_t maxBytes = 256 * 1024;
    const size_t maxLines = 512;
    const size_t maxLineBytes = 1024;
    std::string contents;
    char chunk[4096];
    while (true) {
        size_t n = fread(chunk, 1, sizeof(chunk), f);
        if (contents.size() + n > maxBytes) {
            fclose(f);
            fprintf(stderr, "SCOPE rejected file: exceeds %zu-byte limit; using compiled defaults\n",
                    maxBytes);
            *ok = false;
            return compiledDefaults();
        }
        contents.append(chunk, n);
        if (n < sizeof(chunk)) {
            if (ferror(f)) {
                fclose(f);
                fprintf(stderr, "SCOPE unable to read scope.tsv; using compiled defaults\n");
                *ok = false;
                return compiledDefaults();
            }
            break;
        }
    }
    fclose(f);

    std::vector<std::string> lines;
    size_t lineStart = 0;
    while (lineStart < contents.size()) {
        size_t newline = contents.find('\n', lineStart);
        size_t lineEnd = newline == std::string::npos ? contents.size() : newline;
        if (lineEnd - lineStart > maxLineBytes) {
            fprintf(stderr, "SCOPE rejected file: line exceeds %zu-byte limit; using compiled defaults\n",
                    maxLineBytes);
            *ok = false;
            return compiledDefaults();
        }
        lines.emplace_back(contents, lineStart, lineEnd - lineStart);
        if (lines.size() > maxLines) {
            fprintf(stderr, "SCOPE rejected file: exceeds %zu-line limit; using compiled defaults\n",
                    maxLines);
            *ok = false;
            return compiledDefaults();
        }
        if (newline == std::string::npos) break;
        lineStart = newline + 1;
    }
    if (lines.empty()) {
        fprintf(stderr, "SCOPE rejected line 1: missing anyApp header; using compiled defaults\n");
        *ok = false;
        return compiledDefaults();
    }
    std::string header = lines[0];
    while (!header.empty() && (header.back() == '\n' || header.back() == '\r'))
        header.pop_back();
    if (header != "anyApp\t0" && header != "anyApp\t1") {
        fprintf(stderr, "SCOPE rejected line 1: expected anyApp<TAB>0 or anyApp<TAB>1; using compiled defaults\n");
        *ok = false;
        return compiledDefaults();
    }
    scope.anyApp = header.back() == '1';

    size_t validRows = 0;
    for (size_t i = 1; i < lines.size(); ++i) {
        size_t lineNumber = i + 1;
        std::string row = lines[i];
        while (!row.empty() && (row.back() == '\n' || row.back() == '\r'))
            row.pop_back();
        std::vector<std::string> fields;
        size_t start = 0;
        for (;;) {
            size_t tab = row.find('\t', start);
            fields.push_back(row.substr(start, tab == std::string::npos
                                                  ? std::string::npos : tab - start));
            if (tab == std::string::npos) break;
            start = tab + 1;
        }
        std::string reason;
        if (fields.size() != 6) {
            reason = "expected 6 tab-separated fields";
        } else if (!validPackage(fields[0])) {
            reason = "invalid package";
        } else if (!validAction(fields[1])) {
            reason = "invalid rotateNext action";
        } else if (!validAction(fields[2])) {
            reason = "invalid rotatePrev action";
        } else if (!validAction(fields[3])) {
            reason = "invalid press action";
        } else if (!validAction(fields[4])) {
            reason = "invalid double action";
        } else if (fields[5] != "0" && fields[5] != "1") {
            reason = "camera must be 0 or 1";
        }
        if (!reason.empty()) {
            fprintf(stderr, "SCOPE rejected line %zu: %s\n", lineNumber, reason.c_str());
            continue;
        }
        Actions a;
        a.rotateNext = fields[1];
        a.rotatePrev = fields[2];
        a.press = fields[3];
        a.doublePress = fields[4];
        a.camera = fields[5] == "1";
        scope.apps[fields[0]] = a;
        ++validRows;
    }
    if (validRows == 0) {
        fprintf(stderr, "SCOPE file has zero valid app rows; using compiled defaults\n");
        *ok = false;
        return compiledDefaults();
    }
    *ok = true;
    return scope;
}

static FileStamp fileStamp() {
    FileStamp stamp;
    struct stat st;
    if (stat(SCOPE_FILE, &st) == 0) {
        stamp.exists = true;
        stamp.device = st.st_dev;
        stamp.inode = st.st_ino;
        stamp.size = st.st_size;
        stamp.seconds = st.st_mtim.tv_sec;
        stamp.nanoseconds = st.st_mtim.tv_nsec;
    }
    return stamp;
}

static bool sameStamp(const FileStamp& a, const FileStamp& b) {
    return a.exists == b.exists && (!a.exists ||
           (a.device == b.device && a.inode == b.inode && a.size == b.size &&
            a.seconds == b.seconds && a.nanoseconds == b.nanoseconds));
}

static void logScope(const Scope& scope, bool loaded) {
    fprintf(stderr, "SCOPE apps=%zu anyApp=%d source=%s\n",
            scope.apps.size(), scope.anyApp ? 1 : 0, loaded ? "scope.tsv" : "defaults");
    for (const auto& entry : scope.apps) {
        const Actions& a = entry.second;
        fprintf(stderr, "SCOPE pkg=%s rotateNext=%s rotatePrev=%s press=%s double=%s camera=%d\n",
                entry.first.c_str(), a.rotateNext.c_str(), a.rotatePrev.c_str(),
                a.press.c_str(), a.doublePress.c_str(), a.camera ? 1 : 0);
    }
}

static void reloadScopeIfChanged(bool force = false) {
    std::lock_guard<std::mutex> reloadLock(scope_reload_mtx);
    FileStamp stamp = fileStamp();
    if (!force && hasLoadedStamp && sameStamp(stamp, loadedStamp)) return;
    bool loaded = false;
    Scope next = loadScope(&loaded);
    bool changed;
    {
        std::lock_guard<std::mutex> lock(scope_mtx);
        changed = !hasLoadedStamp || !sameScope(activeScope, next);
        activeScope = next;
    }
    loadedStamp = stamp;
    hasLoadedStamp = true;
    if (changed || force) logScope(next, loaded);
}

static std::string packageFromRecord(const std::string& line) {
    size_t pos = line.find("u0 ");
    if (pos == std::string::npos) return "";
    pos += 3;
    size_t end = line.find_first_of("/} \t", pos);
    if (end == std::string::npos) end = line.size();
    std::string pkg = line.substr(pos, end - pos);
    return validPackage(pkg) ? pkg : "";
}

static bool captureCommand(const char* command, std::string* output) {
    FILE* f = popen(command, "r");
    if (!f) return false;
    char buf[4096];
    while (fgets(buf, sizeof(buf), f)) {
        if (output->size() < 2 * 1024 * 1024) *output += buf;
    }
    int status = pclose(f);
    return WIFEXITED(status) && WEXITSTATUS(status) == 0;
}

static std::string packageFromWindowDump(const std::string& output, bool* focusIsNull) {
    std::istringstream lines(output);
    std::string line;
    bool inDefaultDisplay = false;
    *focusIsNull = true;
    while (std::getline(lines, line)) {
        size_t display = line.find("Display: mDisplayId=");
        if (display != std::string::npos) {
            size_t idStart = display + strlen("Display: mDisplayId=");
            size_t idEnd = line.find_first_not_of("0123456789", idStart);
            inDefaultDisplay = line.substr(idStart, idEnd - idStart) == "0";
            continue;
        }
        if (inDefaultDisplay && line.find("mCurrentFocus=") != std::string::npos) {
            std::string pkg = packageFromRecord(line);
            *focusIsNull = pkg.empty();
            return pkg;
        }
    }
    return "";
}

static std::string packageFromActivityDump(const std::string& output) {
    std::istringstream lines(output);
    std::string line;
    while (std::getline(lines, line)) {
        if (line.find("topResumedActivity=") != std::string::npos)
            return packageFromRecord(line);
    }
    return "";
}

// Poll display 0 once per second; only query activities as a throttled null-focus fallback.
static std::string focusedPackage() {
    std::string windowDump;
    captureCommand("/system/bin/timeout 2 /system/bin/dumpsys window displays 2>/dev/null",
                   &windowDump);
    bool focusIsNull = true;
    std::string pkg = packageFromWindowDump(windowDump, &focusIsNull);
    if (!focusIsNull) return pkg;

    static bool fallbackAttempted = false;
    static long long lastFallbackMs = 0;
    static std::string cachedActivityPackage;
    long long now = nowMs();
    if (!fallbackAttempted || now - lastFallbackMs >= 5000) {
        fallbackAttempted = true;
        lastFallbackMs = now;
        std::string activityDump;
        if (captureCommand(
                "/system/bin/timeout 2 /system/bin/dumpsys activity activities 2>/dev/null",
                &activityDump))
            cachedActivityPackage = packageFromActivityDump(activityDump);
        else
            cachedActivityPackage.clear();
    }
    return cachedActivityPackage;
}

static bool excludedFromAnyApp(const std::string& pkg) {
    auto starts = [&pkg](const char* prefix) {
        return pkg.compare(0, strlen(prefix), prefix) == 0;
    };
    return starts("com.android.launcher") ||
           pkg == "com.sec.android.app.launcher" ||
           pkg == "com.google.android.apps.nexuslauncher" ||
           pkg == "com.android.systemui" ||
           pkg == "com.android.settings" ||
           pkg == "com.android.keyguard" ||
           pkg == "com.android.permissioncontroller" ||
           pkg == "com.google.android.permissioncontroller" ||
           pkg.find("inputmethod") != std::string::npos ||
           pkg == "com.samsung.android.honeyboard" ||
           pkg == "com.sec.android.inputmethod";
}

static bool actionsFor(const Scope& scope, const std::string& pkg, Actions* actions) {
    if (pkg.empty()) return false;
    auto it = scope.apps.find(pkg);
    if (it != scope.apps.end()) {
        *actions = it->second;
        return true;
    }
    if (scope.anyApp && !excludedFromAnyApp(pkg)) {
        *actions = scope.defaults;
        return true;
    }
    return false;
}

static void publishFocusLocked(const std::string& pkg, const Scope& scope) {
    Actions actions;
    bool inScope = actionsFor(scope, pkg, &actions);
    bool rotate = inScope &&
        (actions.rotateNext != "none" || actions.rotatePrev != "none");
    int value = rotate ? 1 : 0;
    char current[PROP_VALUE_MAX] = {0};
    int n = __system_property_get("cmf.scroll.focus", current);
    if (value == lastFocusValue && n == 1 && current[0] == (value ? '1' : '0')
            && current[1] == '\0') return;
    const char* text = value ? "1" : "0";
    if (__system_property_set("cmf.scroll.focus", text) == 0) {
        lastFocusValue = value;
        return;
    }
    // Do not cache a failed write or fork a shell while holding scope_mtx. The next
    // one-second poll retries, and an external successful write is still recognized.
    n = __system_property_get("cmf.scroll.focus", current);
    if (n == 1 && current[0] == text[0] && current[1] == '\0') {
        lastFocusValue = value;
    } else {
        fprintf(stderr, "FOCUS property update failed value=%d\n", value);
    }
}

// Independent 50 ms service-liveness worker. Accessibility focus handoffs remain
// diagnostic only because Samsung can report a stale active window; dumpsys owns routing.
static void handoff_worker() {
    while (running.load(std::memory_order_relaxed)) {
        refreshServiceState();
        usleep(50000);
    }
}

// Existing dumpsys focus poll remains on its own one-second schedule.
static void focus_worker() {
    while (running.load(std::memory_order_relaxed)) {
        long long started = nowMs();
        reloadScopeIfChanged();
        std::string pkg = focusedPackage();
        {
            std::lock_guard<std::mutex> lock(scope_mtx);
            // dumpsys is authoritative; stale accessibility handoffs must never reroute gestures.
            activePackage = pkg;
            publishFocusLocked(activePackage, activeScope);
        }
        long long elapsed = nowMs() - started;
        if (elapsed < 1000) {
            long long remaining = 1000 - elapsed;
            usleep(static_cast<useconds_t>(remaining * 1000));
        }
    }
}

static void runAction(const std::string& pkg, const char* gesture,
                      const std::string& action, unsigned long long seq,
                      long long emittedMs) {
    if (action.empty() || action == "none" || seq == 0 || emittedMs <= 0) return;
    if (!validPackage(pkg) || !validAction(action)) return;
    if (strcmp(gesture, "rotate") != 0 && strcmp(gesture, "press") != 0 &&
        strcmp(gesture, "double") != 0) return;
    fprintf(stderr, "ACTION pkg=%s gesture=%s action=%s seq=%llu emittedMs=%lld\n",
            pkg.c_str(), gesture, action.c_str(), seq, emittedMs);
    std::string command = "/system/bin/am broadcast -a com.cmf.scroll.ACTION --es action " +
        action + " --es pkg " + pkg + " --es gesture " + gesture +
        " --el seq " + std::to_string(seq) +
        " --el emittedMs " + std::to_string(emittedMs) +
        " -p com.cmf.scroll >/dev/null 2>&1";
    system(command.c_str());
}

static void gesture_worker() {
    while (running.load(std::memory_order_relaxed)) {
        std::unique_lock<std::mutex> lock(swipe_mtx);
        swipe_cv.wait_for(lock, std::chrono::milliseconds(500),
                          [] { return !swipe_queue.empty() || !running.load(); });
        if (!running.load(std::memory_order_relaxed)) break;
        if (swipe_queue.empty()) continue;
        int dir = swipe_queue.front();
        swipe_queue.pop_front();
        lock.unlock();

        if (!featureEnabled()) continue;
        Scope scope;
        std::string pkg;
        {
            std::lock_guard<std::mutex> scopeLock(scope_mtx);
            scope = activeScope;
            // The one-second dumpsys worker owns this cache; the 50 ms service worker
            // refreshes heartbeat liveness only.
            pkg = activePackage;
        }
        Actions actions;
        if (!actionsFor(scope, pkg, &actions)) continue;

        const char* gesture = dir == 2 || dir == -2
                ? (dir == 2 ? "press" : "double") : "rotate";
        const std::string& action = dir == 2 || dir == -2
                ? (dir == 2 ? actions.press : actions.doublePress)
                : (dir > 0 ? actions.rotateNext : actions.rotatePrev);
        if (action.empty() || action == "none") continue;
        unsigned long long seq = nextActionSeq.fetch_add(1, std::memory_order_relaxed);
        long long emittedMs = bootTimeMs();
        if (seq == 0 || emittedMs <= 0) continue;
        runAction(pkg, gesture, action, seq, emittedMs);
        usleep(10000);  // small settle; the old 500ms serialized the queue
    }
}

static std::string lowerString(std::string value) {
    std::transform(value.begin(), value.end(), value.begin(),
                   [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    return value;
}

static bool macToken(const std::string& token) {
    return std::count(token.begin(), token.end(), ':') == 5;
}

static std::string lastMacBytes(const std::string& mac) {
    if (mac.size() < 5) return "";
    return lowerString(mac.substr(mac.size() - 5));
}

static bool budsA2dpConnected(const std::string& output) {
    std::string budsSuffix;
    bool inStateMachine = false;
    std::string stateMachineSuffix;
    bool stateMachineConnected = false;
    std::istringstream lines(output);
    std::string line;
    while (std::getline(lines, line)) {
        std::string lower = lowerString(line);
        if (lower.find("cmf") != std::string::npos &&
            lower.find("buds") != std::string::npos) {
            std::istringstream tokens(line);
            std::string token;
            while (tokens >> token) {
                while (!token.empty() && (token.front() == '[' || token.front() == '('))
                    token.erase(token.begin());
                while (!token.empty() && (token.back() == ']' || token.back() == ')' ||
                                          token.back() == ',')) token.pop_back();
                if (macToken(token)) budsSuffix = lastMacBytes(token);
            }
        }

        size_t machine = line.find("A2dpStateMachine for ");
        if (machine != std::string::npos) {
            inStateMachine = true;
            stateMachineSuffix.clear();
            stateMachineConnected = false;
            std::istringstream tokens(line.substr(machine + strlen("A2dpStateMachine for ")));
            std::string token;
            if (tokens >> token && macToken(token))
                stateMachineSuffix = lastMacBytes(token);
        } else if (inStateMachine && lower.find("=== a2dpstatemachine") != std::string::npos) {
            inStateMachine = false;
        }
        if (inStateMachine &&
            (lower.find("statemachine: name=a2dpstatemachine state=connected") != std::string::npos ||
             lower.find("mconnectionstate: connected") != std::string::npos))
            stateMachineConnected = true;
        if (inStateMachine && stateMachineConnected && !budsSuffix.empty() &&
            stateMachineSuffix == budsSuffix) return true;
    }
    return false;
}

static void setBudsProperty(bool connected) {
    const char* value = connected ? "1" : "0";
    if (__system_property_set("cmf.dial.buds", value) != 0) {
        std::string command = std::string("/system/bin/setprop cmf.dial.buds ") + value;
        system(command.c_str());
    }
}

static bool captureBluetooth(std::string* output) {
    FILE* f = popen("/system/bin/timeout 4 /system/bin/dumpsys bluetooth_manager 2>/dev/null", "r");
    if (!f) return false;
    char buf[4096];
    while (fgets(buf, sizeof(buf), f)) {
        if (output->size() < 2 * 1024 * 1024) *output += buf;
    }
    int status = pclose(f);
    return WIFEXITED(status) && WEXITSTATUS(status) == 0;
}

static void buds_worker() {
    while (running.load(std::memory_order_relaxed)) {
        std::string output;
        if (captureBluetooth(&output))
            setBudsProperty(budsA2dpConnected(output));
        for (int i = 0; i < 50 && running.load(std::memory_order_relaxed); ++i)
            usleep(100000);
    }
}

void enqueue_swipe(int dir) {
    {
        std::lock_guard<std::mutex> lock(swipe_mtx);
        if (swipe_queue.size() < 8) swipe_queue.push_back(dir);
    }
    swipe_cv.notify_one();
}

static int startLogcat(FILE** output) {
    std::string timestamp = std::to_string(static_cast<long long>(time(nullptr)));
    int fds[2];
    if (pipe2(fds, O_CLOEXEC) != 0) return -1;
    pid_t pid = fork();
    if (pid < 0) {
        close(fds[0]);
        close(fds[1]);
        return -1;
    }
    if (pid == 0) {
        close(fds[0]);
        if (dup2(fds[1], STDOUT_FILENO) < 0) _exit(127);
        close(fds[1]);
        execl("/system/bin/logcat", "logcat", "-v", "threadtime", "-s",
              "CMFMediaKey:D", "CMFRotate:D", "-T", timestamp.c_str(),
              static_cast<char*>(nullptr));
        _exit(127);
    }
    close(fds[1]);
    FILE* pipe = fdopen(fds[0], "r");
    if (pipe == nullptr) {
        close(fds[0]);
        kill(pid, SIGTERM);
        waitpid(pid, nullptr, 0);
        return -1;
    }
    // poll() must see every line in the kernel pipe, not only stdio's first buffered line.
    setvbuf(pipe, nullptr, _IONBF, 0);
    *output = pipe;
    return pid;
}

static void stopLogcat(FILE* pipe, pid_t pid) {
    if (pid > 0) kill(pid, SIGTERM);
    if (pipe != nullptr) fclose(pipe);
    if (pid > 0) {
        int status = 0;
        while (waitpid(pid, &status, 0) < 0 && errno == EINTR) {}
    }
}

int main() {
    int lockfd = open("/data/adb/cmf_media.pid", O_CREAT | O_RDWR | O_CLOEXEC, 0644);
    if (lockfd < 0) { fprintf(stderr, "cannot open lock file\n"); return 1; }
    fcntl(lockfd, F_SETFD, FD_CLOEXEC);
    if (flock(lockfd, LOCK_EX | LOCK_NB) != 0) {
        fprintf(stderr, "another instance is running\n");
        return 0;
    }
    ftruncate(lockfd, 0);
    dprintf(lockfd, "%d\n", getpid());

    setvbuf(stderr, nullptr, _IONBF, 0);
    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = handle_signal;
    sigaction(SIGINT, &sa, nullptr);
    sigaction(SIGTERM, &sa, nullptr);

    fprintf(stderr, "CMF media daemon v22 started (config-driven actions, root camera fallback deferred)\n");
    activeScope = compiledDefaults();
    reloadScopeIfChanged(true);

    std::thread touch_thread(gesture_worker);
    std::thread handoff_thread(handoff_worker);
    std::thread focus_thread(focus_worker);
    std::thread buds_thread(buds_worker);

    // Remove logcat orphans from a previous daemon before starting our own.
    system("/system/bin/pkill -f \"logcat -v threadtime -s CMFMediaKey\" >/dev/null 2>&1");

    FILE* pipe = nullptr;
    pid_t logcatPid = startLogcat(&pipe);
    if (!pipe) {
        running.store(false);
        swipe_cv.notify_all();
        touch_thread.join();
        handoff_thread.join();
        focus_thread.join();
        buds_thread.join();
        disarmHooks();
        close(lockfd);
        return 1;
    }
    int pfd = fileno(pipe);

    char line[1024];
    long long last_ms = 0;
    long long last_rotate_ms = 0;
    syncFlagFromApp();
    while (running.load(std::memory_order_relaxed) && !stopRequested) {
        syncFlagFromApp();
        struct pollfd p{pfd, POLLIN, 0};
        int pr = poll(&p, 1, 500);
        if (pr < 0) { if (errno == EINTR) continue; break; }
        if (pr == 0) continue;
        if (!fgets(line, sizeof(line), pipe)) break;

        if (strstr(line, "CMFRotate:")) {
            if (!featureEnabled()) continue;
            int rdir = 0;
            if (strstr(line, "NEXT")) rdir = +1;
            else if (strstr(line, "PREV")) rdir = -1;
            if (!rdir) continue;
            long long rnow = nowMs();
            if (rnow - last_rotate_ms < 80) continue;
            last_rotate_ms = rnow;
            fprintf(stderr, "ROTATE dir=%d\n", rdir);
            enqueue_swipe(rdir);
            continue;
        }
        if (!strstr(line, "CMFMediaKey:")) continue;
        int dir = 0;
        if (strstr(line, "NEXT")) dir = +2;
        else if (strstr(line, "PREV")) dir = -2;
        if (!dir || !featureEnabled()) continue;

        long long now = nowMs();
        if (now - last_ms < 250) continue;
        last_ms = now;
        fprintf(stderr, "KEY dir=%d\n", dir > 0 ? 1 : -1);
        enqueue_swipe(dir);
    }

    running.store(false);
    swipe_cv.notify_all();
    disarmHooks();
    stopLogcat(pipe, logcatPid);
    touch_thread.join();
    handoff_thread.join();
    focus_thread.join();
    buds_thread.join();
    disarmHooks();
    close(lockfd);
    return 0;
}
