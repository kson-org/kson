import subprocess
import sys


def test_module_level_kson_object_does_not_crash_at_exit():
    # A kson object kept at module scope is finalized during interpreter shutdown.
    # That used to call into an already destroyed JVM and segfault (exit code 139).
    code = (
        "from kson import TranspileOptions\n"
        "OPTIONS = TranspileOptions.Json(retain_embed_tags=False)\n"
        "def unused() -> None:\n"
        "    pass\n"
    )
    for _ in range(5):
        result = subprocess.run([sys.executable, "-c", code], capture_output=True)
        assert result.returncode == 0, result.stderr.decode()
