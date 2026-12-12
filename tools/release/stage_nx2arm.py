import argparse
import hashlib
import json
from pathlib import Path, PurePosixPath
import posixpath
import shutil
import tarfile
from zipfile import ZipFile, ZIP_DEFLATED


UPSTREAM_VERSION = 'v0.5.0-alpha01'
UPSTREAM_SHA256 = '46feb9fa75c5b1c3be6cc5f0dfae3ce75f05d399de93c9ee6f8451848d4964bd'
# The APK describes the base profile set. The release ZIP is the separate rolling set.
BASE_PROFILES_SHA256 = '2bc7a58bb8d2d66be3c19f422afcb47d2bc6cea0076975077fc32cd56e37040c'


def safe_name(name):
    parts = PurePosixPath(name).parts
    if not parts or name.startswith('/') or '..' in parts or '\\' in name:
        raise ValueError(f'Unsafe entry: {name}')
    return parts


def tar_member(member, prefix, archive, output):
    member.name = member.name.removeprefix(prefix + '/')
    safe_name(member.name)
    member.mode &= 0o777
    member.pax_headers.pop('path', None)
    member.pax_headers.pop('linkpath', None)
    if member.islnk():
        if not member.linkname.startswith(prefix + '/'):
            raise ValueError(f'Hard link crosses payload directory: {member.linkname}')
        member.linkname = member.linkname.removeprefix(prefix + '/')
        safe_name(member.linkname)
    elif member.issym():
        parent = posixpath.dirname(member.name)
        link = member.linkname
        if link.startswith('/'):
            member.linkname = posixpath.relpath(link.lstrip('/') or '.', parent or '.')
        normalized = posixpath.normpath(posixpath.join(parent, member.linkname))
        if normalized == '..' or normalized.startswith('../'):
            raise ValueError(f'Symlink escapes payload: {member.name}')
    elif not (member.isdir() or member.isfile()):
        raise ValueError(f'Unexpected entry kind: {member.name}')
    output.addfile(member, archive.extractfile(member) if member.isfile() else None)


def verify_apk(apk_path):
    with apk_path.open('rb') as f:
        apk_sha = hashlib.file_digest(f, 'sha256').hexdigest()
    if apk_sha != UPSTREAM_SHA256:
        raise ValueError('The release APK does not match the published SHA-256')


def stage_overlay_font(apk, output):
    font = apk.read('assets/font/ui.bin')
    if len(font) < 8 or font[:4] != b'NXPF':
        raise ValueError('Invalid nx2Arm overlay font')
    licenses = [info for info in apk.infolist()
                if info.filename.startswith('assets/font/') and info.filename.endswith('.txt')]
    if not any(info.filename == 'assets/font/OFL.txt' for info in licenses):
        raise ValueError('Missing nx2Arm overlay font license')
    output.mkdir(parents=True, exist_ok=False)
    (output / 'ui.bin').write_bytes(font)
    for info in licenses:
        path = output.joinpath(*safe_name(info.filename)[2:])
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(apk.read(info))


ROLLING_FILE = 'nx2arm-profiles-rolling-r1-cedaee93.zip'
ROLLING_SHA256 = '1eeafa1a60038dcaebfdd2fc4fef3378dbc4e30cd322a13e31a4cb27244d0f6b'


def stage_profiles(profiles, output):
    with profiles.open('rb') as source:
        if hashlib.file_digest(source, 'sha256').hexdigest() != ROLLING_SHA256:
            raise ValueError('Expected the official rolling profile ZIP')
    with ZipFile(profiles) as archive:
        data = json.loads(archive.read('manifest.json'))
        if (not data['commit'].startswith('cedaee93') or len(data['ids']) != data['count']
                or not all(f'{title}/game.tsv' in archive.namelist() for title in data['ids'])):
            raise ValueError('Invalid rolling profile manifest')
    shutil.copyfile(profiles, output / ROLLING_FILE)


def stage_edge(apk, output):
    prefix = 'assets/configs/edge/'
    manifest = apk.read(prefix + 'manifest.json')
    config = json.loads(manifest)
    refs = config['base_refs']
    if (config['schema'] != 'nx2a.config.v2' or config['title'] != 'edge'
            or config['base_code_version'] != '0.5.0@cedaee93' or not refs
            or {'overlay/' + key for key in refs} != set(config['files'])):
        raise ValueError('Incorrect nx2Arm Edge manifest')
    remaining = dict(refs)
    with tarfile.open(output / 'tools.pkg', 'r|gz') as tools:
        for entry in tools:
            if entry.name not in refs:
                continue
            ref = remaining.pop(entry.name)
            if (ref['state'] != 'exact' or not entry.isfile() or
                    hashlib.file_digest(tools.extractfile(entry), 'sha256').hexdigest() != ref['digest']):
                raise ValueError(f'Edge base mismatch: {entry.name}')
    if any(ref['state'] != 'absent' for ref in remaining.values()):
        raise ValueError('Missing Edge base files')
    with ZipFile(output / 'edge.zip', 'w', compression=ZIP_DEFLATED) as archive:
        archive.writestr('manifest.json', manifest)
        for name, digest in config['files'].items():
            if safe_name(name)[1] not in ('porter', 'nxnative'):
                raise ValueError(f'Invalid Edge tree: {name}')
            data = apk.read(prefix + name)
            if hashlib.sha256(data).hexdigest() != digest:
                raise ValueError(f'Invalid Edge payload: {name}')
            archive.writestr(name, data)
    print(f'Verified nx2Arm Edge, {len(refs)} overlays ({len(remaining)} additions)')


def stage(apk_path, output):
    verify_apk(apk_path)
    seen = set()
    with ZipFile(apk_path) as apk:
        manifest = json.loads(apk.read('assets/manifest.json'))
        if manifest['schema'] != 'nx2a.phone-assets.v2':
            raise ValueError('Unexpected nx2Arm payload format')
        payload_stamp = apk.read('assets/payload-stamp').decode('ascii').strip()
        profiles_manifest = apk.read('assets/profiles.json')
        if json.loads(profiles_manifest)['sha256'] != BASE_PROFILES_SHA256:
            raise ValueError('The APK profile metadata does not match the expected base profile set')
        output.mkdir(parents=True, exist_ok=False)
        (output / 'profiles.json').write_bytes(profiles_manifest)
        (output / 'libadrenotools.so').write_bytes(apk.read('lib/arm64-v8a/libadrenotools.so'))
        stage_overlay_font(apk, output / 'font')
        with apk.open('assets/payload.pkg') as raw, tarfile.open(fileobj=raw, mode='r|gz') as src, \
                tarfile.open(output / 'rootfs.pkg', 'w:gz', compresslevel=5) as rootfs, \
                tarfile.open(output / 'dotnet.pkg', 'w:gz', compresslevel=5) as dotnet, \
                tarfile.open(output / 'tools.pkg', 'w:gz', compresslevel=5) as tools:
            for member in src:
                parts = safe_name(member.name)
                if len(parts) == 1 or parts[0] == 'agent':
                    continue
                if parts[0] == 'rootfs':
                    tar_member(member, 'rootfs', src, rootfs)
                    continue
                if parts[:3] == ('tool', 'toolchain', 'dotnet'):
                    if len(parts) > 3:
                        tar_member(member, 'tool/toolchain/dotnet', src, dotnet)
                    continue
                if parts[0] != 'tool':
                    raise ValueError(f'Unexpected payload tree: {member.name}')
                seen.add(member.name)
                tar_member(member, 'tool', src, tools)
        stage_edge(apk, output)
        for name in ('tool/porter/phone_cli.py', 'tool/tools/nx_extract/nx_extract.dll', 'tool/tools/dmsh_xlate/dmsh_xlate.dll', 'tool/toolchain/clang/bin/clang'):
            if name not in seen:
                raise ValueError(f'Missing required tool: {name}')
    identifier = hashlib.sha256(f'horizon-split-tar-v2:{payload_stamp}'.encode()).hexdigest()
    (output / 'build-id').write_text(identifier + '\n', encoding='ascii')
    print(f'Staged {len(seen)} tool entries and both environment archives from nx2Arm {UPSTREAM_VERSION}')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=f'Prepare Horizon tools from nx2Arm {UPSTREAM_VERSION}')
    parser.add_argument('apk', type=Path)
    parser.add_argument('output', type=Path, help='New output directory')
    parser.add_argument('--profiles', type=Path, help='Official rolling ZIP to bundle for optional offline import')
    args = parser.parse_args()
    stage(args.apk, args.output)
    if args.profiles:
        stage_profiles(args.profiles, args.output)
