"""Adapt the pinned upstream virtual accessory build to a position-aware curtain."""
import json
from pathlib import Path
import shutil
import sys

sdk = Path(sys.argv[1]).resolve()
example = sdk / "examples/virtual-device-app"
android = example / "android"
shutil.copyfile(Path(__file__).with_name("SlideCover.cpp"), android / "java/SlideCover.cpp")
build = android / "BUILD.gn"
source = build.read_text()
needle = '    "java/AppImpl.cpp",'
assert source.count(needle) == 1
if '    "java/SlideCover.cpp",' not in source:
    build.write_text(source.replace(needle, needle + '\n    "java/SlideCover.cpp",'))
app_impl = android / "java/AppImpl.cpp"
source = app_impl.read_text()
source = source.replace("    chip::DeviceLayer::PlatformMgr().AddEventHandler(",
                        "    (void) chip::DeviceLayer::PlatformMgr().AddEventHandler(")
source = source.replace("    Server::GetInstance().GetFabricTable().AddFabricDelegate(",
                        "    (void) Server::GetInstance().GetFabricTable().AddFabricDelegate(")
app_impl.write_text(source)
jni = android / "java/DeviceApp-JNI.cpp"
source = jni.read_text()
source = source.replace("    PreServerInit();", "    (void) PreServerInit();")
source = source.replace("    emberAfSetDeviceTypeList(", "    (void) emberAfSetDeviceTypeList(")
jni.write_text(source)
server = sdk / "src/app/server/Server.cpp"
source = server.read_text()
needle = "mCommissioningWindowManager.OpenBasicCommissioningWindow(initParams.discoveryTimeout)"
replacement = ("mCommissioningWindowManager.OpenBasicCommissioningWindow("
               "initParams.discoveryTimeout, CommissioningWindowAdvertisement::kDnssdOnly)")
if replacement not in source:
    assert source.count(needle) == 1
    server.write_text(source.replace(needle, replacement))
builder = sdk / "scripts/build/builders/android.py"
source = builder.read_text()
needle = "    def gradlewBuildExampleAndroid(self):\n"
replacement = needle + '        if self.app.ExampleName() == "virtual-device-app":\n            return\n'
if replacement not in source:
    assert source.count(needle) == 1
    builder.write_text(source.replace(needle, replacement))
zap = example / "virtual-device-common/virtual-device-app.zap"
model = json.loads(zap.read_text())
root_endpoint = next(item for item in model["endpoints"] if item["endpointId"] == 0)
root_clusters = model["endpointTypes"][root_endpoint["endpointTypeIndex"]]["clusters"]
# This accessory does not need locale settings or user labels. The Android server
# lacks the DeviceInfoProvider required by several of these clusters.
for cluster in root_clusters:
    if cluster["code"] in {0x002B, 0x002C, 0x002D, 0x0041}:
        cluster["enabled"] = 0
    # Android manages Wi-Fi. This on-network accessory has no Matter network driver.
    if cluster["code"] == 0x0031:
        cluster["enabled"] = 0
endpoint = model["endpointTypes"][1]
kind = dict(endpoint["deviceTypeRef"], code=514, name="MA-windowcovering", label="MA-windowcovering")
endpoint.update(deviceTypeRef=kind, deviceTypes=[kind], deviceVersions=[3], deviceIdentifiers=[514],
                deviceTypeName=kind["name"], deviceTypeCode=514, name=kind["name"])
model["endpoints"][1]["endpointTypeName"] = kind["name"]
curtain_clusters = {0x0003, 0x001D, 0x0102}  # Identify, Descriptor, Window Covering
for cluster in endpoint["clusters"]:
    if cluster["code"] not in curtain_clusters:
        cluster["enabled"] = 0
cover = next(cluster for cluster in endpoint["clusters"] if cluster["code"] == 258)
for attr in cover["attributes"]:
    if attr["name"] == "FeatureMap":
        attr["defaultValue"] = "0x00000005"
    if attr["name"] == "Type":
        attr["defaultValue"] = "0x04"
    if attr["name"] == "EndProductType":
        attr["defaultValue"] = "0x06"
    if attr["name"] == "ConfigStatus":
        attr["defaultValue"] = "0x0B"
for cmd in cover["commands"]:
    cmd["isEnabled"] = int(cmd["name"] in {"UpOrOpen", "DownOrClose", "StopMotion", "GoToLiftPercentage"})
zap.write_text(json.dumps(model, indent=2) + '\n')
