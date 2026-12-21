import base64
import hashlib
import io
import os
import time
import zipfile


DIST_INFO = "cubex_timeout_fixture-0.0.1.dist-info"
METADATA = b"Metadata-Version: 2.1\nName: cubex-timeout-fixture\nVersion: 0.0.1\n"
WHEEL = b"Wheel-Version: 1.0\nRoot-Is-Purelib: true\nTag: py3-none-any\n"


def prepare_metadata_for_build_wheel(metadata_directory, config_settings=None):
    path = os.path.join(metadata_directory, DIST_INFO)
    os.makedirs(path, exist_ok=True)
    for name, content in (("METADATA", METADATA), ("WHEEL", WHEEL)):
        with open(os.path.join(path, name), "wb") as metadata:
            metadata.write(content)
    return DIST_INFO


def build_wheel(wheel_directory, config_settings=None, metadata_directory=None):
    delay = int(os.environ.get("CUBEX_TEST_BUILD_DELAY_SECONDS", "660"))
    if not 0 <= delay <= 7200:
        raise ValueError("CUBEX_TEST_BUILD_DELAY_SECONDS must be between 0 and 7200")
    print(f"CubeX timeout test: waiting {delay}s during dependency build", flush=True)
    time.sleep(delay)

    filename = "cubex_timeout_fixture-0.0.1-py3-none-any.whl"
    record = io.StringIO()
    with zipfile.ZipFile(os.path.join(wheel_directory, filename), "w") as wheel:
        for name, content in (("METADATA", METADATA), ("WHEEL", WHEEL)):
            path = f"{DIST_INFO}/{name}"
            wheel.writestr(path, content)
            digest = base64.urlsafe_b64encode(hashlib.sha256(content).digest())
            record.write(f"{path},sha256={digest.decode().rstrip('=')},{len(content)}\n")
        record_path = f"{DIST_INFO}/RECORD"
        record.write(f"{record_path},,\n")
        wheel.writestr(record_path, record.getvalue())
    return filename
