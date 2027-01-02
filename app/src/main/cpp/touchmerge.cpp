// Объединяет настоящий тачскрин и палец скрипта в одно виртуальное устройство.
// Работает только внутри процесса Shizuku (права shell).
#include <jni.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <fcntl.h>
#include <unistd.h>
#include <poll.h>
#include <sys/ioctl.h>
#include <cstdio>
#include <cstring>
#include <cerrno>
#include <ctime>
#include <mutex>
#include <thread>
#include <vector>
#include <string>

static std::mutex lock;
static int phys = -1, virt = -1;
static const int SCRIPT_FINGERS = 10;
static bool running = false, stopping = false, physDown = false;
static int scriptMask = 0; // какие пальцы скрипта сейчас нажаты
static int slotCount = 0, physSlot = 0, trackNext = 0;
static input_absinfo ax, ay, at, ap, am;
static bool hasPressure = false, hasMajor = false;
static float zones[8] = {}; // кнопки Стоп и ✕: l, t, r, b в долях сенсора
static int hit = 0;
static int posX[64] = {}, posY[64] = {};
static std::vector<bool> active; // какие слоты заняты настоящими пальцами

// запись действий
static bool recording = false;
static long long recStart = 0;
static std::vector<int> rec; // по 5 чисел: мс, слот, действие, u, v (в миллионных)
static bool recDown[64] = {};
static int recX[64] = {}, recY[64] = {};

static long long nowMs() {
    timespec t{};
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000LL + t.tv_nsec / 1000000;
}

static void record(unsigned long long fresh) {
    if (!recording) return;
    int now = (int) (nowMs() - recStart);
    for (int s = 0; s < 64; s++) {
        bool down = s < (int) active.size() && active[s];
        int kind;
        if (fresh & (1ULL << s)) kind = 0;
        else if (recDown[s] && !down) kind = 2;
        else if (recDown[s] && (posX[s] != recX[s] || posY[s] != recY[s])) kind = 1;
        else continue;
        recDown[s] = kind != 2 && down;
        recX[s] = posX[s];
        recY[s] = posY[s];
        int u = (int) ((long long) (posX[s] - ax.minimum) * 1000000 / (ax.maximum - ax.minimum));
        int v = (int) ((long long) (posY[s] - ay.minimum) * 1000000 / (ay.maximum - ay.minimum));
        rec.insert(rec.end(), {now, s, kind, u, v});
        // очень быстрое касание: нажали и отпустили в одном кадре
        if (kind == 0 && !down) rec.insert(rec.end(), {now + 10, s, 2, u, v});
    }
}

static bool bit(const unsigned char *a, int n) { return a[n / 8] & (1 << (n % 8)); }

static void emit(int type, int code, int value) {
    input_event e{};
    e.type = type;
    e.code = code;
    e.value = value;
    if (write(virt, &e, sizeof(e)) < 0) stopping = true;
}

static void finishFrame() {
    bool touch = physDown || scriptMask != 0;
    emit(EV_KEY, BTN_TOUCH, touch);
    emit(EV_KEY, BTN_TOOL_FINGER, touch);
    emit(EV_SYN, SYN_REPORT, 0);
}

static int findScreen() {
    int best = -1, bestSize = 0;
    for (int i = 0; i < 32; i++) {
        char path[32];
        snprintf(path, sizeof(path), "/dev/input/event%d", i);
        int fd = open(path, O_RDONLY);
        if (fd < 0) continue;
        unsigned char abs[ABS_CNT / 8 + 1] = {}, prop[INPUT_PROP_CNT / 8 + 1] = {};
        ioctl(fd, EVIOCGBIT(EV_ABS, sizeof(abs)), abs);
        ioctl(fd, EVIOCGPROP(sizeof(prop)), prop);
        input_absinfo x{};
        if (bit(abs, ABS_MT_SLOT) && bit(abs, ABS_MT_POSITION_X) && bit(prop, INPUT_PROP_DIRECT) &&
            ioctl(fd, EVIOCGABS(ABS_MT_POSITION_X), &x) == 0 && x.maximum > bestSize) {
            if (best >= 0) close(best);
            best = fd;
            bestSize = x.maximum;
        } else {
            close(fd);
        }
    }
    return best;
}

static bool createVirtual() {
    virt = open("/dev/uinput", O_WRONLY);
    if (virt < 0) return false;

    unsigned char abs[ABS_CNT / 8 + 1] = {}, keys[KEY_CNT / 8 + 1] = {}, prop[INPUT_PROP_CNT / 8 + 1] = {};
    ioctl(phys, EVIOCGBIT(EV_ABS, sizeof(abs)), abs);
    ioctl(phys, EVIOCGBIT(EV_KEY, sizeof(keys)), keys);
    ioctl(phys, EVIOCGPROP(sizeof(prop)), prop);

    ioctl(virt, UI_SET_EVBIT, EV_KEY);
    ioctl(virt, UI_SET_EVBIT, EV_ABS);
    for (int k = 0; k < KEY_CNT; k++) if (bit(keys, k)) ioctl(virt, UI_SET_KEYBIT, k);
    ioctl(virt, UI_SET_KEYBIT, BTN_TOUCH);
    ioctl(virt, UI_SET_KEYBIT, BTN_TOOL_FINGER);
    for (int p = 0; p < INPUT_PROP_CNT; p++) if (bit(prop, p)) ioctl(virt, UI_SET_PROPBIT, p);

    for (int c = ABS_MT_SLOT; c < ABS_CNT; c++) {
        if (!bit(abs, c)) continue;
        uinput_abs_setup s{};
        s.code = c;
        ioctl(phys, EVIOCGABS(c), &s.absinfo);
        if (c == ABS_MT_SLOT) {
            slotCount = s.absinfo.maximum + 1;
            physSlot = s.absinfo.value;
            s.absinfo.maximum += SCRIPT_FINGERS; // слоты для пальцев скрипта
        }
        ioctl(virt, UI_SET_ABSBIT, c);
        if (ioctl(virt, UI_ABS_SETUP, &s) < 0) return false;
    }
    ioctl(phys, EVIOCGABS(ABS_MT_POSITION_X), &ax);
    ioctl(phys, EVIOCGABS(ABS_MT_POSITION_Y), &ay);
    ioctl(phys, EVIOCGABS(ABS_MT_TRACKING_ID), &at);
    hasPressure = bit(abs, ABS_MT_PRESSURE) && ioctl(phys, EVIOCGABS(ABS_MT_PRESSURE), &ap) == 0;
    hasMajor = bit(abs, ABS_MT_TOUCH_MAJOR) && ioctl(phys, EVIOCGABS(ABS_MT_TOUCH_MAJOR), &am) == 0;

    uinput_setup u{};
    ioctl(phys, EVIOCGID, &u.id);
    strcpy(u.name, "autoclicker-touch");
    return ioctl(virt, UI_DEV_SETUP, &u) == 0 && ioctl(virt, UI_DEV_CREATE) == 0;
}

static void closeAll() {
    if (virt >= 0) {
        ioctl(virt, UI_DEV_DESTROY);
        close(virt);
    }
    if (phys >= 0) {
        ioctl(phys, EVIOCGRAB, 0);
        close(phys);
    }
    virt = phys = -1;
    hit = 0;
    memset(zones, 0, sizeof(zones));
    running = physDown = false;
    scriptMask = 0;
}

static void forward() {
    std::vector<input_event> frame;
    while (true) {
        pollfd p{phys, POLLIN, 0};
        int n = poll(&p, 1, 50);
        std::lock_guard<std::mutex> g(lock);
        // выключаемся только когда все пальцы подняты, чтобы касание не оборвалось
        bool fingers = false;
        for (bool a : active) fingers = fingers || a;
        if (stopping && !fingers && scriptMask == 0) break;
        if (n <= 0) continue;

        input_event e{};
        if (read(phys, &e, sizeof(e)) != sizeof(e)) break;
        if (e.type == EV_SYN && e.code == SYN_DROPPED) {
            for (int s = 0; s < slotCount; s++) {
                emit(EV_ABS, ABS_MT_SLOT, s);
                emit(EV_ABS, ABS_MT_TRACKING_ID, -1);
                active[s] = false;
            }
            physDown = false;
            frame.clear();
            finishFrame();
            continue;
        }
        if (!(e.type == EV_SYN && e.code == SYN_REPORT)) {
            frame.push_back(e);
            continue;
        }
        unsigned long long fresh = 0; // слоты, где палец только что коснулся
        emit(EV_ABS, ABS_MT_SLOT, physSlot);
        for (const input_event &f : frame) {
            if (f.type == EV_ABS && f.code == ABS_MT_SLOT) physSlot = f.value;
            if (f.type == EV_ABS && f.code == ABS_MT_TRACKING_ID && physSlot >= 0 && physSlot < slotCount)
                active[physSlot] = f.value >= 0;
            if (f.type == EV_ABS && physSlot >= 0 && physSlot < 64) {
                if (f.code == ABS_MT_TRACKING_ID && f.value >= 0) fresh |= 1ULL << physSlot;
                if (f.code == ABS_MT_POSITION_X) posX[physSlot] = f.value;
                if (f.code == ABS_MT_POSITION_Y) posY[physSlot] = f.value;
            }
            if (f.type == EV_KEY && f.code == BTN_TOUCH) {
                physDown = f.value != 0;
                continue;
            }
            if (f.type == EV_KEY && f.code == BTN_TOOL_FINGER) continue;
            if (f.type == EV_ABS && f.code < ABS_MT_SLOT) continue;
            emit(f.type, f.code, f.value);
        }
        for (int s = 0; s < 64; s++) {
            if (!(fresh & (1ULL << s))) continue;
            float u = (float) (posX[s] - ax.minimum) / (ax.maximum - ax.minimum);
            float v = (float) (posY[s] - ay.minimum) / (ay.maximum - ay.minimum);
            for (int z = 0; z < 2; z++) {
                const float *r = zones + z * 4;
                if (u >= r[0] && v >= r[1] && u < r[2] && v < r[3]) hit = z + 1;
            }
        }
        record(fresh);
        frame.clear();
        finishFrame();
    }
    std::lock_guard<std::mutex> g(lock);
    closeAll();
}

static std::string startMerge() {
    {
        std::lock_guard<std::mutex> g(lock);
        if (running) {
            stopping = false;
            hit = 0;
            return "";
        }
        phys = findScreen();
        if (phys < 0) return "не найден или недоступен тачскрин в /dev/input";
        if (!createVirtual()) {
            std::string err = std::string("нет доступа к /dev/uinput: ") + strerror(errno);
            closeAll();
            return err;
        }
    }
    usleep(800000); // Android должен успеть увидеть новое устройство
    // захватываем экран только когда на нём нет пальцев
    for (int i = 0; i < 300; i++) {
        unsigned char keys[KEY_CNT / 8 + 1] = {};
        ioctl(phys, EVIOCGKEY(sizeof(keys)), keys);
        if (!bit(keys, BTN_TOUCH)) break;
        usleep(10000);
    }
    std::lock_guard<std::mutex> g(lock);
    if (ioctl(phys, EVIOCGRAB, 1) < 0) {
        std::string err = std::string("не удалось захватить тачскрин: ") + strerror(errno);
        closeAll();
        return err;
    }
    // пока ждали, номер текущего слота мог измениться
    input_absinfo cur{};
    if (ioctl(phys, EVIOCGABS(ABS_MT_SLOT), &cur) == 0) physSlot = cur.value;
    active.assign(slotCount, false);
    running = true;
    stopping = false;
    hit = 0;
    std::thread(forward).detach();
    return "";
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_autoclicker_TouchService_nativeStart(JNIEnv *env, jobject) {
    return env->NewStringUTF(startMerge().c_str());
}

// action: 0 нажать, 1 двигать, 2 отпустить; u и v от 0 до 1 в портретной ориентации
extern "C" JNIEXPORT void JNICALL
Java_com_example_autoclicker_TouchService_nativeFinger(JNIEnv *, jobject, jint action, jint id, jfloat u, jfloat v) {
    std::lock_guard<std::mutex> g(lock);
    if (!running || id < 0 || id >= SCRIPT_FINGERS) return;
    emit(EV_ABS, ABS_MT_SLOT, slotCount + id);
    if (action == 0) {
        trackNext = (trackNext + 1) % 1000;
        emit(EV_ABS, ABS_MT_TRACKING_ID, at.maximum - trackNext);
        if (hasPressure) emit(EV_ABS, ABS_MT_PRESSURE, ap.maximum / 2 + 1);
        if (hasMajor) emit(EV_ABS, ABS_MT_TOUCH_MAJOR, am.maximum / 16 + 1);
        scriptMask |= 1 << id;
    }
    if (action == 2) {
        emit(EV_ABS, ABS_MT_TRACKING_ID, -1);
        scriptMask &= ~(1 << id);
    } else {
        emit(EV_ABS, ABS_MT_POSITION_X, ax.minimum + (int) (u * (ax.maximum - ax.minimum)));
        emit(EV_ABS, ABS_MT_POSITION_Y, ay.minimum + (int) (v * (ay.maximum - ay.minimum)));
    }
    finishFrame();
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_autoclicker_TouchService_nativeStop(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> g(lock);
    stopping = true;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_autoclicker_TouchService_nativeHit(JNIEnv *env, jobject, jfloatArray rects) {
    std::lock_guard<std::mutex> g(lock);
    env->GetFloatArrayRegion(rects, 0, 8, zones);
    int h = hit;
    hit = 0;
    return h;
}

// включает или выключает запись; возвращает время начала
extern "C" JNIEXPORT jlong JNICALL
Java_com_example_autoclicker_TouchService_nativeRecord(JNIEnv *, jobject, jboolean on) {
    std::lock_guard<std::mutex> g(lock);
    recording = on;
    // во время записи кнопок Стоп нет: касания не должны «нажать» на их старое место
    hit = 0;
    memset(zones, 0, sizeof(zones));
    rec.clear();
    memset(recDown, 0, sizeof(recDown));
    recStart = nowMs();
    return recStart;
}

// отдаёт накопленное порциями, чтобы длинная запись не упиралась в размер передачи
extern "C" JNIEXPORT jintArray JNICALL
Java_com_example_autoclicker_TouchService_nativeRead(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> g(lock);
    int n = (int) rec.size();
    if (n > 50000) n = 50000;
    jintArray out = env->NewIntArray(n);
    if (n > 0) env->SetIntArrayRegion(out, 0, n, rec.data());
    rec.erase(rec.begin(), rec.begin() + n);
    return out;
}
