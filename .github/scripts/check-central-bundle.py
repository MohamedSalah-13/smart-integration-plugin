"""Checks the Maven Central bundle that `-Pcentral-release deploy -DskipUpload` builds.

Usage: python3 check-central-bundle.py <central-bundle.zip> <version>

It fails when a file Central requires is missing, when a checksum is wrong, when local-repository
files leak into the bundle, or when a POM still carries an unresolved ${...} version. Signatures
(.asc) are allowed but not required, because the CI build does not sign.
"""
import hashlib
import sys
import xml.etree.ElementTree as ET
import zipfile

GROUP_PATH = "io/github/mohamedsalah-13"
PARENT = "smart-integration-parent"
JARS = ["smart-integration-plugin", "smart-integration-spring-boot-starter"]
CHECKSUMS = {".md5": hashlib.md5, ".sha1": hashlib.sha1, ".sha256": hashlib.sha256, ".sha512": hashlib.sha512}
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def main(bundle_path, version):
    errors = []
    with zipfile.ZipFile(bundle_path) as bundle:
        # Bundles built on Windows use backslashes; the release runs on Linux, but accept both.
        entries = {info.filename.replace("\\", "/"): info for info in bundle.infolist() if not info.is_dir()}

        def read(name):
            return bundle.read(entries[name])

        def base(artifact):
            return f"{GROUP_PATH}/{artifact}/{version}/{artifact}-{version}"

        expected = [base(PARENT) + ".pom"]
        for artifact in JARS:
            expected += [base(artifact) + suffix for suffix in (".pom", ".jar", "-sources.jar", "-javadoc.jar")]

        for name in expected:
            if name not in entries:
                errors.append(f"missing {name}")
                continue
            data = read(name)
            if not data:
                errors.append(f"empty {name}")
            for extension, algorithm in CHECKSUMS.items():
                checksum = name + extension
                if checksum not in entries:
                    if extension in (".md5", ".sha1"):
                        errors.append(f"missing {checksum} (Central requires MD5 and SHA-1)")
                    continue
                if read(checksum).decode("ascii").split()[0] != algorithm(data).hexdigest():
                    errors.append(f"wrong checksum in {checksum}")

        allowed = set(expected)
        allowed |= {name + extension for name in expected for extension in CHECKSUMS}
        allowed |= {name + ".asc" for name in expected}
        allowed |= {name + ".asc" + extension for name in expected for extension in CHECKSUMS}
        for name in sorted(set(entries) - allowed):
            errors.append(f"unexpected file {name}")

        for artifact in JARS:
            jars = {
                ".jar": ".class",
                "-sources.jar": ".java",
                "-javadoc.jar": "index.html",
            }
            for suffix, marker in jars.items():
                name = base(artifact) + suffix
                if name in entries:
                    with zipfile.ZipFile(bundle.open(entries[name])) as jar:
                        if not any(entry.endswith(marker) for entry in jar.namelist()):
                            errors.append(f"{name} contains no {marker} file")

        poms = [base(PARENT) + ".pom"] + [base(artifact) + ".pom" for artifact in JARS]
        for name in poms:
            if name not in entries:
                continue
            text = read(name).decode("utf-8")
            pom = ET.fromstring(text)
            own_version = pom.findtext("m:version", namespaces=NS) or pom.findtext("m:parent/m:version", namespaces=NS)
            if own_version != version:
                errors.append(f"{name} has version {own_version}, expected {version}")
            if "${revision}" in text:
                errors.append(f"{name} still contains ${{revision}}")
            for field in ("name", "description"):
                if not pom.findtext(f"m:{field}", namespaces=NS):
                    errors.append(f"{name} has no <{field}>")
            if name.endswith(f"{PARENT}-{version}.pom"):
                for path in ("m:url", "m:licenses/m:license", "m:developers/m:developer", "m:scm/m:url"):
                    if pom.find(path, NS) is None:
                        errors.append(f"{name} has no <{path.replace('m:', '')}>")
            else:
                parent = (pom.findtext("m:parent/m:artifactId", namespaces=NS), pom.findtext("m:parent/m:version", namespaces=NS))
                if parent != (PARENT, version):
                    errors.append(f"{name} has parent {parent}, expected ({PARENT}, {version})")

    if errors:
        print(f"Central bundle check failed for {bundle_path}:")
        for error in errors:
            print(f"  - {error}")
        return 1
    print(f"Central bundle OK: {len(entries)} files for the parent, library and starter {version}.")
    return 0


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    sys.exit(main(sys.argv[1], sys.argv[2]))
