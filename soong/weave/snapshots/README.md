# Thermal vanilla snapshot (global fallback)
#
# Full copy of hardware/google/pixel/thermal/ as reference vanilla for any
# ROM whose tree lacks it (e.g. RR has no hardware/google/pixel at all).
# Source is our Lineage-based tree, shared by these builds.
#
# Used by soong/weave/weave_apply.py: when the live
# tree file (manifest "rel") is MISSING, the applicator falls back to
# snapshots/<rel> as the patch/copy base. Patch mismatches still
# fail loudly — the snapshot only covers absent files, never drift.
#
# Soong blindness: build files in here MUST NOT keep a Soong-visible name.
# Android.bp is stored as Android.bp.snapshot (same content, ignored by
# Soong, which only parses files named exactly Android.bp). Same rule for
# any future *.mk. Never rename back inside this directory.
