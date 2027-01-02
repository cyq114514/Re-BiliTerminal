"""Phase 2 UI shard execution & evidence collection adapter built on PR #371 (v2 protocol).

Shadow-only local/offline execution and evidence aggregation layer:
- Never modifies production workflows or existing gates;
- Never reduces or splits test classes;
- Always emits shadow_only=True, merge_authorized=False, replace_existing_gate=False.
"""

SCHEMA_VERSION = 1
SHADOW_ONLY = True
MERGE_AUTHORIZED = False
REPLACE_EXISTING_GATE = False
