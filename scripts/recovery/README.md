# Stock recovery package inputs

The [flasher](../flasher.py) uses these four files to create the install
and restore packages for the Nokia 8110 4G. KaiForward redistributes each
file unchanged under its original license. For installation, follow the
[recovery guide](../../README.md#44-flash-firmware-from-recovery).

## Table of contents

- [1. Verify the files](#1-verify-the-files)
- [2. Source revision](#2-source-revision)
- [3. BusyBox and uClibc](#3-busybox-and-uclibc)
- [4. Android recovery updater](#4-android-recovery-updater)
- [5. Android test key](#5-android-test-key)

## 1. Verify the files

Run this from the repository root and compare each digest with the table.

```sh
cd scripts/recovery
sha256sum update-binary busybox testkey.x509.pem testkey.pk8
```

| File | SHA-256 |
|---|---|
| `update-binary` | `492c4408b564bdd63e3861289da9c00e1aad82ccfa827c7209af15b22390e2b4` |
| `busybox` | `eab7d79401911369d90960e44d4148c6b8cb082239e8c63b1beafcf8a02c1fb1` |
| `testkey.x509.pem` | `a4384ba815b9499a5ce349b4e33c1755278873fe2eac150a068823f526e6dbde` |
| `testkey.pk8` | `495675d32e89a149d5abe191f4e9c0e218b9068714e9b53a7c91e164a0741a23` |

If a digest differs, check the file against the pinned Gerda revision below
before packaging images. The flasher expects all four files in this directory.

<a name="where-these-copies-came-from"></a>

## 2. Source revision

The copies come from [Gerda's system repository](https://gitlab.com/project-pris/system)
at revision `0b8d4b1e99efb570e6770b59384c850c1b788d96`.

| Gerda path | Role in recovery |
| --- | --- |
| `tools/stockerize/update-binary` | Runs the package's edify script |
| `src/system/bin/busybox` | Provides shell commands for verification and flashing |
| `tools/keys/testkey.x509.pem` and `tools/keys/testkey.pk8` | Certificate and signing key accepted by stock recovery |

<a name="busybox"></a>

## 3. BusyBox and uClibc

The static ARM executable matches the official [BusyBox 1.20.0 armv6l binary](https://busybox.net/downloads/binaries/1.20.0/busybox-armv6l)
byte for byte. BusyBox uses [GPL-2.0-only](LICENSE.busybox). The binary
statically links uClibc 0.9.33.2 under [LGPL 2.1](LICENSE.uClibc).

| Corresponding source | SHA-256 |
| --- | --- |
| [BusyBox 1.20.0](https://busybox.net/downloads/busybox-1.20.0.tar.bz2) | `3c56508d984db1178664241ad548d118fb0aa71cdd2f8a9a93038e50b3b2bf16` |
| [uClibc 0.9.33.2](https://uclibc.org/downloads/uClibc-0.9.33.2.tar.bz2) | `988d2c777e0605fe253d12157f71ec68f25d1bb8428725d2b7460bf9977e1662` |

The [build manifest](https://busybox.net/downloads/binaries/1.20.0/MANIFEST)
identifies Aboriginal Linux Mercurial revision 1535 for the build scripts and
configuration. See the [Aboriginal Linux mirror](https://github.com/landley/aboriginal).

<a name="update-binary"></a>

## 4. Android recovery updater

`update-binary` is a static ARM build of the Android 4-era
[recovery interpreter](https://android.googlesource.com/platform/bootable/recovery).
Android's code uses the [Apache License 2.0](LICENSE.AOSP). The binary
also contains bionic, zlib, bzip2 and bspatch under permissive licenses.

The source of the vendor module `bootable/recovery/duadummy` in this binary
has not been identified.

<a name="testkeyx509pem-testkeypk8"></a>

## 5. Android test key

The certificate and key match `target/product/security/testkey.*` in the
[Android build repository](https://android.googlesource.com/platform/build)
byte for byte. They use the [Apache License 2.0](LICENSE.AOSP).

> This test key is public. A signature made with it cannot identify who
> built the package. Keep the Android app's release signing key separate.
