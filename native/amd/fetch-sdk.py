"""Install just AMD's pinned AMF public headers for both native builds."""
from pathlib import Path
import shutil
import subprocess
import tempfile

here = Path(__file__).resolve().parent
revision = "57ee0cfb0e1a08d9041f77435653794c1b012be0"  # AMF 1.5.3
source = "https://github.com/GPUOpen-LibrariesAndSDKs/AMF.git"
include = Path("amf/public/include")
dest = here / "sdk"


def install():
    if dest.exists():
        if (dest / "revision").is_file() and (dest / "revision").read_text().strip() == revision \
                and (dest / include / "core/Factory.h").is_file():
            return
        raise SystemExit(f"Move the previous SDK out of {dest} before installing AMF {revision}")
    with tempfile.TemporaryDirectory(dir=here, prefix=".amf-") as directory:
        repo = Path(directory) / "source"
        def git(*args):
            subprocess.run(["git", "-C", repo, *args], check=True)
        repo.mkdir()
        git("init", "--quiet")
        git("remote", "add", "origin", source)
        git("sparse-checkout", "set", include.as_posix())
        git("fetch", "--filter=blob:none", "--depth=1", "origin", revision)
        git("checkout", "--detach", revision)
        stage = repo.parent / "sdk"
        shutil.copytree(repo / include, stage / include)
        (stage / "revision").write_text(revision + "\n")
        stage.rename(dest)


if __name__ == "__main__":
    install()
    print(f"AMF 1.5.3 headers: {dest / include}")
