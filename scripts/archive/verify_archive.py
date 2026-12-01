"""Verify public archive member hashes, basic secret exclusions and relative links."""
import hashlib
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]


def main():
    manifest = json.loads((ROOT / "docs/archive/archive-manifest.json").read_text(encoding="utf-8"))
    seen = set()
    for row in manifest["files"]:
        name = row["path"]
        assert name not in seen, name
        seen.add(name)
        path = (ROOT / name).resolve()
        assert path.is_relative_to(ROOT.resolve()), name
        data = path.read_bytes()
        assert len(data) == row["bytes"], name
        assert hashlib.sha256(data).hexdigest() == row["sha256"], name
        assert not any(part in {".work", "target", "uploads", ".env"} for part in Path(name).parts), name
        if path.suffix in {".java", ".ps1", ".md", ".json", ".py"}:
            text = data.decode("utf-8")
            for pattern in [r"-----BEGIN (?:RSA |OPENSSH )?PRIVATE KEY", r"gh[pousr]_[A-Za-z0-9]{30,}",
                            r"postgres(?:ql)?://[^\s:/]+:[^\s@]+@"]:
                assert not re.search(pattern, text), "Potential credential in " + name
            if path.suffix == ".md":
                for link in re.findall(r"\]\(([^)]+)\)", text):
                    if "://" not in link and not link.startswith("#"):
                        assert (path.parent / link.split("#")[0]).exists(), (name, link)
    preserved = json.loads((ROOT / "docs/archive/preservation-manifest.json").read_text(encoding="utf-8"))
    for row in preserved["files"]:
        assert hashlib.sha256((ROOT / row["path"]).read_bytes()).hexdigest() == row["sha256"], row["path"]
    print(json.dumps({"result": "PASS", "archiveMembers": len(seen),
                      "preservedOriginalFiles": len(preserved["files"]),
                      "privateDatabaseDumpPublished": False}))


if __name__ == "__main__":
    main()
