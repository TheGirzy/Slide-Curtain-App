#include <jni.h>
#include <atomic>
#include <app/clusters/window-covering-server/CodegenIntegration.h>
#include <platform/CHIPDeviceLayer.h>

namespace wc = chip::app::Clusters::WindowCovering;
namespace {
constexpr chip::EndpointId endpoint = 1;
constexpr int idle = -2;
constexpr int stop = -1;
std::atomic<int> pending{idle};
class CurtainDelegate final : public wc::WindowCoveringDelegate {
public:
    void OnTargetPositionLiftChanged(chip::app::DataModel::Nullable<chip::Percent100ths> position) override {
        if (!position.IsNull()) target = position.Value();
    }
    CHIP_ERROR HandleMovement(wc::WindowCoveringType type) override {
        if (type != wc::WindowCoveringType::Lift) return CHIP_ERROR_UNSUPPORTED_CHIP_FEATURE;
        pending.store(target);
        return CHIP_NO_ERROR;
    }
    CHIP_ERROR HandleStopMotion() override {
        pending.store(stop);
        return CHIP_NO_ERROR;
    }
private:
    int target = 0;
};
CurtainDelegate delegate;
}

extern "C" JNIEXPORT void JNICALL Java_nl_slide_local_MatterNative_attach(JNIEnv *, jobject) {
    chip::DeviceLayer::StackLock lock;
    pending.store(idle);
    wc::SetDefaultDelegate(endpoint, &delegate);
}
extern "C" JNIEXPORT jint JNICALL Java_nl_slide_local_MatterNative_take(JNIEnv *, jobject) {
    return pending.exchange(idle);
}
extern "C" JNIEXPORT void JNICALL Java_nl_slide_local_MatterNative_report(JNIEnv *, jobject, jint value) {
    chip::DeviceLayer::StackLock lock;
    wc::NPercent100ths position;
    if (value >= 0 && value <= 10000) position.SetNonNull(static_cast<uint16_t>(value));
    wc::LiftPositionSet(endpoint, position);
}
