// Streams die temperature, fan speed, power of the Mac, GPU power and display brightness as one JSON object per second.
// Runs without root. Uses private macOS interfaces, so every value is optional.
#include <CoreFoundation/CoreFoundation.h>
#include <CoreGraphics/CoreGraphics.h>
#include <IOKit/IOKitLib.h>
#include <dlfcn.h>
#include <mach/mach_time.h>
#include <math.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

// --- Private declarations ---------------------------------------------------
typedef struct __IOHIDEventSystemClient *HIDClientRef;
typedef struct __IOHIDServiceClient *HIDServiceRef;
typedef struct __IOHIDEvent *HIDEventRef;
extern HIDClientRef IOHIDEventSystemClientCreate(CFAllocatorRef);
extern void IOHIDEventSystemClientSetMatching(HIDClientRef, CFDictionaryRef);
extern CFArrayRef IOHIDEventSystemClientCopyServices(HIDClientRef);
extern HIDEventRef IOHIDServiceClientCopyEvent(HIDServiceRef, int64_t, int32_t, int64_t);
extern CFTypeRef IOHIDServiceClientCopyProperty(HIDServiceRef, CFStringRef);
extern double IOHIDEventGetFloatValue(HIDEventRef, int32_t);

typedef struct __IOReportSubscription *ReportRef;
extern CFMutableDictionaryRef IOReportCopyChannelsInGroup(CFStringRef, CFStringRef, uint64_t, uint64_t, uint64_t);
extern ReportRef IOReportCreateSubscription(void *, CFMutableDictionaryRef, CFMutableDictionaryRef *, uint64_t, CFTypeRef);
extern CFDictionaryRef IOReportCreateSamples(ReportRef, CFMutableDictionaryRef, CFTypeRef);
extern CFDictionaryRef IOReportCreateSamplesDelta(CFDictionaryRef, CFDictionaryRef, CFTypeRef);
extern CFStringRef IOReportChannelGetChannelName(CFDictionaryRef);
extern CFStringRef IOReportChannelGetUnitLabel(CFDictionaryRef);
extern int64_t IOReportSimpleGetIntegerValue(CFDictionaryRef, int);

enum { kHIDTemperatureEvent = 15, kSMCReadKey = 5, kSMCKeyInfo = 9 };

// --- Temperature ------------------------------------------------------------
static CFArrayRef temperatureServices(void) {
    int page = 0xff00, usage = 5;
    CFNumberRef values[] = {CFNumberCreate(NULL, kCFNumberIntType, &page), CFNumberCreate(NULL, kCFNumberIntType, &usage)};
    CFStringRef keys[] = {CFSTR("PrimaryUsagePage"), CFSTR("PrimaryUsage")};
    CFDictionaryRef match = CFDictionaryCreate(NULL, (const void **)keys, (const void **)values, 2,
                                               &kCFTypeDictionaryKeyCallBacks, &kCFTypeDictionaryValueCallBacks);
    HIDClientRef client = IOHIDEventSystemClientCreate(NULL);
    if (!client) return NULL;
    IOHIDEventSystemClientSetMatching(client, match);
    return IOHIDEventSystemClientCopyServices(client);
}

static double hottestDie(CFArrayRef services) {
    double hottest = NAN;
    for (CFIndex i = 0; services && i < CFArrayGetCount(services); i++) {
        HIDServiceRef service = (HIDServiceRef)CFArrayGetValueAtIndex(services, i);
        CFTypeRef name = IOHIDServiceClientCopyProperty(service, CFSTR("Product"));
        if (!name) continue;
        bool isDie = CFGetTypeID(name) == CFStringGetTypeID() && CFStringFind(name, CFSTR("tdie"), 0).location != kCFNotFound;
        CFRelease(name);
        HIDEventRef event = isDie ? IOHIDServiceClientCopyEvent(service, kHIDTemperatureEvent, 0, 0) : NULL;
        if (!event) continue;
        double t = IOHIDEventGetFloatValue(event, kHIDTemperatureEvent << 16);
        CFRelease(event);
        if (t > 0 && t < 130 && !(t <= hottest)) hottest = t;
    }
    return hottest;
}

// --- Fans and power (SMC) ---------------------------------------------------
typedef struct {
    uint32_t key;
    struct { uint8_t major, minor, build, reserved; uint16_t release; } version;
    struct { uint16_t version, length; uint32_t cpu, gpu, memory; } limits;
    struct { uint32_t size, type; uint8_t attributes; } info;
    uint8_t result, status, command;
    uint32_t index;
    uint8_t bytes[32];
} SMCMessage;

static bool smcCall(io_connect_t smc, SMCMessage *in, SMCMessage *out) {
    size_t size = sizeof *out;
    return IOConnectCallStructMethod(smc, 2, in, sizeof *in, out, &size) == KERN_SUCCESS && out->result == 0;
}

static bool smcRead(io_connect_t smc, const char *key, SMCMessage *out) {
    SMCMessage in = {.key = (uint32_t)key[0] << 24 | key[1] << 16 | key[2] << 8 | key[3], .command = kSMCKeyInfo};
    if (!smcCall(smc, &in, out)) return false;
    in.info.size = out->info.size;
    in.command = kSMCReadKey;
    return smcCall(smc, &in, out);
}

static double averageFanSpeed(io_connect_t smc) {
    SMCMessage reply = {0};
    if (!smc || !smcRead(smc, "FNum", &reply)) return NAN;
    int count = reply.bytes[0], read = 0;
    double sum = 0;
    for (int i = 0; i < count && i < 10; i++) {
        char key[5];
        float rpm;
        snprintf(key, sizeof key, "F%dAc", i);
        if (!smcRead(smc, key, &reply)) continue;
        memcpy(&rpm, reply.bytes, sizeof rpm);
        sum += rpm;
        read++;
    }
    return read ? sum / read : NAN;
}

// Power of the whole Mac. Models report it under different keys and leave the others at zero:
// the system total, the DC input, or the main rail of the board.
static double systemWatts(io_connect_t smc) {
    const char *keys[] = {"PSTR", "PDTR", "PD0R"};
    for (size_t i = 0; smc && i < sizeof keys / sizeof *keys; i++) {
        SMCMessage reply = {0};
        float watts;
        if (!smcRead(smc, keys[i], &reply)) continue;
        memcpy(&watts, reply.bytes, sizeof watts);
        if (watts > 0.5 && watts < 2000) return watts;
    }
    return NAN;
}

// --- GPU power (IOReport) ---------------------------------------------------
static double joulesPerUnit(CFStringRef unit) {
    if (!unit) return NAN;
    if (CFStringFind(unit, CFSTR("nJ"), 0).location != kCFNotFound) return 1e-9;
    if (CFStringFind(unit, CFSTR("uJ"), 0).location != kCFNotFound) return 1e-6;
    if (CFStringFind(unit, CFSTR("mJ"), 0).location != kCFNotFound) return 1e-3;
    return NAN;
}

static double gpuJoules(CFDictionaryRef delta) {
    CFArrayRef channels = CFDictionaryGetValue(delta, CFSTR("IOReportChannels"));
    for (CFIndex i = 0; channels && i < CFArrayGetCount(channels); i++) {
        CFDictionaryRef channel = CFArrayGetValueAtIndex(channels, i);
        CFStringRef name = IOReportChannelGetChannelName(channel);
        if (name && CFEqual(name, CFSTR("GPU Energy")))
            return IOReportSimpleGetIntegerValue(channel, 0) * joulesPerUnit(IOReportChannelGetUnitLabel(channel));
    }
    return NAN;
}

// --- Display brightness -----------------------------------------------------
// From 0 to 1. Prefers a display with a light sensor, because its brightness follows the light in the room.
// A sleeping display counts as dark.
static double displayBrightness(void) {
    static int (*getBrightness)(CGDirectDisplayID, float *);
    static bool (*hasLightSensor)(CGDirectDisplayID);
    static bool loaded;
    if (!loaded) {
        void *services = dlopen("/System/Library/PrivateFrameworks/DisplayServices.framework/DisplayServices", RTLD_LAZY);
        if (services) {
            getBrightness = dlsym(services, "DisplayServicesGetBrightness");
            hasLightSensor = dlsym(services, "DisplayServicesHasAmbientLightCompensation");
        }
        loaded = true;
    }
    CGDirectDisplayID displays[16];
    uint32_t count = 0;
    if (!getBrightness || CGGetOnlineDisplayList(16, displays, &count) != kCGErrorSuccess) return NAN;
    double found = NAN;
    for (uint32_t i = 0; i < count; i++) {
        float brightness;
        if (getBrightness(displays[i], &brightness) != 0) continue;
        double value = CGDisplayIsAsleep(displays[i]) ? 0 : brightness;
        if (hasLightSensor && hasLightSensor(displays[i])) return value;
        if (isnan(found)) found = value;
    }
    return found;
}

static void printField(const char *name, double value, const char *end) {
    if (isnan(value)) printf("\"%s\":null%s", name, end);
    else printf("\"%s\":%.2f%s", name, value, end);
}

int main(void) {
    CFArrayRef services = temperatureServices();
    io_connect_t smc = 0;
    io_service_t smcService = IOServiceGetMatchingService(0, IOServiceMatching("AppleSMC"));
    if (smcService) IOServiceOpen(smcService, mach_task_self(), 0, &smc);

    CFMutableDictionaryRef subscribed = NULL, channels = IOReportCopyChannelsInGroup(CFSTR("Energy Model"), NULL, 0, 0, 0);
    ReportRef report = channels ? IOReportCreateSubscription(NULL, channels, &subscribed, 0, NULL) : NULL;
    CFDictionaryRef previous = report ? IOReportCreateSamples(report, subscribed, NULL) : NULL;
    uint64_t then = clock_gettime_nsec_np(CLOCK_UPTIME_RAW);

    for (;;) {
        sleep(1);
        double watts = NAN;
        uint64_t now = clock_gettime_nsec_np(CLOCK_UPTIME_RAW);
        CFDictionaryRef current = report ? IOReportCreateSamples(report, subscribed, NULL) : NULL;
        if (current && previous) {
            CFDictionaryRef delta = IOReportCreateSamplesDelta(previous, current, NULL);
            if (delta) {
                watts = gpuJoules(delta) / ((now - then) / 1e9);
                CFRelease(delta);
            }
        }
        if (previous) CFRelease(previous);
        previous = current;
        then = now;

        printf("{");
        printField("temperature", hottestDie(services), ",");
        printField("fanRpm", averageFanSpeed(smc), ",");
        printField("systemWatts", systemWatts(smc), ",");
        printField("gpuWatts", watts, ",");
        printField("displayBrightness", displayBrightness(), "}\n");
        if (fflush(stdout) != 0) return 0;  // The reader is gone.
    }
}
