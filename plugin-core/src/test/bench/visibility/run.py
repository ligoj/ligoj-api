#!/usr/bin/env python3
"""Times the visibility queries captured from Hibernate on the bench database.

Usage: run.py <sql-dir> [query-name-prefix...]
Each <name>.sql file holds one statement with JDBC '?' placeholders; PARAMS binds them for the principal "bench",
not administrator. Prints the median execution time of 3 EXPLAIN ANALYZE runs, without per-node timing overhead, and the number of returned rows.
"""
import json
import os
import re
import statistics
import subprocess
import sys
from pathlib import Path

USER, CRITERIA, ADMIN, LIMIT = "'bench'", "''", "false", "10"
HIDDEN, VISIBLE = "1", "12"  # project not visible by "bench", project where "bench" is member
U4, U5, U6 = [USER] * 4, [USER] * 5, [USER] * 6

PARAMS = {
    "company.findAll.1": [ADMIN] + U4,
    "company.findAllWrite.1": [ADMIN] + [USER] * 3,
    "company.findAllAdmin.1": [ADMIN] + [USER] * 3,
    "group.findAll.1": [ADMIN] + U4,
    "group.findAllWrite.1": [ADMIN] + [USER] * 3,
    "group.findAllAdmin.1": [ADMIN] + [USER] * 3,
    "group.findAllPage.1": [CRITERIA, ADMIN] + U4 + [LIMIT],
    "group.findAllPage.2": [CRITERIA, ADMIN] + U4,
    "delegate.findAllByUser.1": [USER] * 3,
    "delegate.findAllPage.1": [ADMIN] + U6 + ["NULL", "NULL"] + [CRITERIA] * 4 + [LIMIT],
    "delegate.findAllPage.2": [ADMIN] + U6 + ["NULL", "NULL"] + [CRITERIA] * 4,
    "node.countNodeSubscriptions.1": [ADMIN] + [USER] * 3,
    "project.findAllLight.1": [ADMIN] + U6 + [CRITERIA] * 3 + [LIMIT],
    "project.findAllLight.2": [ADMIN] + U6 + [CRITERIA] * 3,
    "project.findOneVisible.1.hidden": [HIDDEN, ADMIN] + U5,
    "project.findOneVisible.1.visible": [VISIBLE, ADMIN] + U5,
    "project.isVisible.1.hidden": [HIDDEN, ADMIN] + U5,
    "project.isManageSubscription.1.hidden": [HIDDEN, ADMIN] + [USER] * 7,
    "subscription.findAllVisibleLight.1": [ADMIN] + U6,
}

# Set-based rewrites (sql-variants): the granting DNs of the user take 4 user parameters, computed once per query
VARIANT_PARAMS = {
    "group.findAll.1": [ADMIN] + U4,
    "project.findAllLight.2": [ADMIN, USER] + U4 + [CRITERIA] * 3,
    "subscription.findAllVisibleLight.1": [ADMIN, USER] + U4,
}

# Switched repositories (sql-after): granting DNs take 4 user parameters for read, 3 for write and admin
U3 = [USER] * 3
AFTER_PARAMS = {
    "company.findAll.1": [ADMIN] + U4,
    "company.findAllWrite.1": [ADMIN] + U3,
    "company.findAllAdmin.1": [ADMIN] + U3,
    "group.findAll.1": [ADMIN] + U4,
    "group.findAllWrite.1": [ADMIN] + U3,
    "group.findAllAdmin.1": [ADMIN] + U3,
    "group.findAllPage.1": [CRITERIA, ADMIN] + U4 + [LIMIT],
    "group.findAllPage.2": [CRITERIA, ADMIN] + U4,
    "project.findAllLight.1": [ADMIN, USER] + U4 + [CRITERIA] * 3 + [LIMIT],
    "project.findAllLight.2": [ADMIN, USER] + U4 + [CRITERIA] * 3,
    "subscription.findAllVisibleLight.1": [ADMIN, USER] + U4,
    # Lookups narrowed by key: a visible group, company and 3 subscriptions of a visible project
    "group.findById.1": ["'prj-0012'", ADMIN] + U4,
    "company.findById.1": ["'int-01'", ADMIN] + U4,
    "subscription.findAllVisible.1": ["34", "35", "36", ADMIN] + U6,
}


def bind(sql: str, params: list) -> str:
    parts = sql.split("?")
    if len(parts) - 1 != len(params):
        raise ValueError(f"{len(parts) - 1} placeholders, {len(params)} parameters")
    return "".join(p + (params[i] if i < len(params) else "") for i, p in enumerate(parts))


def psql(sql: str) -> str:
    return subprocess.run(["podman", "exec", "-i", "ligoj-db-ligoj-db", "psql", "-X", "-q", "-t", "-A", "-U", "ligoj",
                           "-d", "ligoj_bench", "-v", "ON_ERROR_STOP=1"], input="SET statement_timeout = 300000;\n" + os.environ.get("BENCH_SET", "") + "\n" + sql, capture_output=True, text=True,
                          check=True).stdout


def main():
    folder, prefixes = Path(sys.argv[1]), sys.argv[2:]
    params_map = AFTER_PARAMS if "after" in folder.name else VARIANT_PARAMS if "variant" in folder.name else PARAMS
    for name, params in params_map.items():
        if prefixes and not any(name.startswith(p) for p in prefixes):
            continue
        file = folder / (re.sub(r"\.(hidden|visible)$", "", name) + ".sql")
        if not file.exists():
            continue
        sql = bind(file.read_text().strip().rstrip(";"), params)
        times = []
        for _ in range(3):
            plan = json.loads(psql(f"EXPLAIN (ANALYZE, TIMING OFF, FORMAT JSON) {sql};"))[0]
            times.append(plan["Execution Time"])
        rows = psql(f"SELECT count(*) FROM ({sql}) q;").strip()
        print(f"{name:42} {statistics.median(times):10.1f} ms  rows={rows}", flush=True)


if __name__ == "__main__":
    main()
