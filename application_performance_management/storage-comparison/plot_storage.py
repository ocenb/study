#!/usr/bin/env python3
"""Plot PostgreSQL vs MongoDB latency and throughput comparison charts."""

from __future__ import annotations

import json
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
import numpy as np

ROOT = Path(__file__).resolve().parent
EVIDENCE_DIR = ROOT / "evidence"


def main() -> None:
    data = json.loads((EVIDENCE_DIR / "storage-metrics.json").read_text(encoding="utf-8"))
    pg = data["results"]["postgres"]
    mg = data["results"]["mongo"]

    fig, axes = plt.subplots(1, 3, figsize=(15.5, 4.9), dpi=160)
    pg_color = "#0969da"
    mg_color = "#1a7f37"

    # Panel 1: Write throughput (records/sec) for 1, batch 100, batch 1000
    ax = axes[0]
    labels = ["1 запись\n(single)", "Пакет\n100 зап.", "Пакет\n1 000 зап."]
    x = np.arange(len(labels))
    w = 0.34
    pg_w = [
        pg["insert_one"]["throughput_per_sec"],
        pg["insert_batch_100"]["throughput_per_sec"],
        pg["insert_batch_1000"]["throughput_per_sec"],
    ]
    mg_w = [
        mg["insert_one"]["throughput_per_sec"],
        mg["insert_batch_100"]["throughput_per_sec"],
        mg["insert_batch_1000"]["throughput_per_sec"],
    ]
    b1 = ax.bar(x - w / 2, pg_w, w, label="PostgreSQL 17 (JPA)", color=pg_color)
    b2 = ax.bar(x + w / 2, mg_w, w, label="MongoDB 8.0", color=mg_color)
    for bar, v in zip(b1, pg_w):
        ax.text(bar.get_x() + bar.get_width() / 2, v * 1.03, f"{v:,.0f}", ha="center", va="bottom", fontsize=8.5)
    for bar, v in zip(b2, mg_w):
        ax.text(bar.get_x() + bar.get_width() / 2, v * 1.03, f"{v:,.0f}", ha="center", va="bottom", fontsize=8.5)
    ax.set_title("Запись: пропускная способность")
    ax.set_ylabel("Записей в секунду (rec/s)")
    ax.set_xticks(x, labels)
    ax.set_ylim(0, max(pg_w + mg_w) * 1.22)
    ax.grid(axis="y", linestyle="--", alpha=0.4)

    # Panel 2: Sequential read & company update p50 latency (ms)
    ax = axes[1]
    labels2 = ["Чтение\nпо ключу", "Город +\n7 дней", "Навык +\n7 дней", "Обновление\nкомпании"]
    x2 = np.arange(len(labels2))
    pg_l = [
        pg["read_by_id_seq"]["p50_ms"],
        pg["filter_city_week_seq"]["p50_ms"],
        pg["filter_skill_week_seq"]["p50_ms"],
        pg["update_company"]["p50_ms"],
    ]
    mg_l = [
        mg["read_by_id_seq"]["p50_ms"],
        mg["filter_city_week_seq"]["p50_ms"],
        mg["filter_skill_week_seq"]["p50_ms"],
        mg["update_company"]["p50_ms"],
    ]
    b1 = ax.bar(x2 - w / 2, pg_l, w, label="PostgreSQL 17 (JPA)", color=pg_color)
    b2 = ax.bar(x2 + w / 2, mg_l, w, label="MongoDB 8.0", color=mg_color)
    for bar, v in zip(b1, pg_l):
        ax.text(bar.get_x() + bar.get_width() / 2, v + max(pg_l + mg_l) * 0.02, f"{v:.1f}", ha="center", va="bottom", fontsize=8.5)
    for bar, v in zip(b2, mg_l):
        ax.text(bar.get_x() + bar.get_width() / 2, v + max(pg_l + mg_l) * 0.02, f"{v:.1f}", ha="center", va="bottom", fontsize=8.5)
    ax.set_title("Чтение и обновление: медиана p50")
    ax.set_ylabel("Задержка p50, мс")
    ax.set_xticks(x2, labels2)
    ax.set_ylim(0, max(pg_l + mg_l) * 1.24)
    ax.grid(axis="y", linestyle="--", alpha=0.4)

    # Panel 3: wrk concurrent throughput (req/s) for read queries
    ax = axes[2]
    labels3 = ["Чтение\nпо ключу", "Город +\n7 дней", "Навык +\n7 дней"]
    x3 = np.arange(len(labels3))
    pg_t = [
        pg["read_by_id_wrk"]["requests_per_sec"],
        pg["filter_city_week_wrk"]["requests_per_sec"],
        pg["filter_skill_week_wrk"]["requests_per_sec"],
    ]
    mg_t = [
        mg["read_by_id_wrk"]["requests_per_sec"],
        mg["filter_city_week_wrk"]["requests_per_sec"],
        mg["filter_skill_week_wrk"]["requests_per_sec"],
    ]
    b1 = ax.bar(x3 - w / 2, pg_t, w, label="PostgreSQL 17 (JPA)", color=pg_color)
    b2 = ax.bar(x3 + w / 2, mg_t, w, label="MongoDB 8.0", color=mg_color)
    for bar, v in zip(b1, pg_t):
        ax.text(bar.get_x() + bar.get_width() / 2, v + max(pg_t + mg_t) * 0.02, f"{v:,.0f}", ha="center", va="bottom", fontsize=8.5)
    for bar, v in zip(b2, mg_t):
        ax.text(bar.get_x() + bar.get_width() / 2, v + max(pg_t + mg_t) * 0.02, f"{v:,.0f}", ha="center", va="bottom", fontsize=8.5)
    ax.set_title("Конкурентное чтение (wrk, 16 соед.)")
    ax.set_ylabel("Запросов в секунду (req/s)")
    ax.set_xticks(x3, labels3)
    ax.set_ylim(0, max(pg_t + mg_t) * 1.24)
    ax.grid(axis="y", linestyle="--", alpha=0.4)

    handles, legend_labels = axes[0].get_legend_handles_labels()
    fig.legend(handles, legend_labels, loc="upper center", ncol=2, frameon=False, bbox_to_anchor=(0.5, 1.03))
    fig.tight_layout(rect=[0, 0, 1, 0.92])
    out_path = EVIDENCE_DIR / "postgres-vs-mongo.png"
    fig.savefig(out_path, dpi=160, bbox_inches="tight")
    plt.close(fig)
    print(f"Saved chart: {out_path}")


if __name__ == "__main__":
    main()
