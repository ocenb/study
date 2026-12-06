#!/usr/bin/env python3
"""Plot Caffeine vs Redis caching benchmarks from cache-metrics.json."""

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
    data = json.loads((EVIDENCE_DIR / "cache-metrics.json").read_text(encoding="utf-8"))
    single = data["single_instance"]
    two = data["two_instances"]

    fig, axes = plt.subplots(1, 3, figsize=(15, 4.7), dpi=160)

    # Panel 1: Miss vs Hit latency on GET /api/vacancies/analytics
    ax = axes[0]
    providers = [("Caffeine", "caffeine"), ("Redis", "redis")]
    x = np.arange(len(providers))
    w = 0.34
    miss_vals = [single[k]["curl"]["analytics"]["miss_ms_median"] for _, k in providers]
    hit_vals = [single[k]["curl"]["analytics"]["hit_ms_median"] for _, k in providers]
    b1 = ax.bar(x - w / 2, miss_vals, w, label="Промах (1-й вызов, БД)", color="#cf222e")
    b2 = ax.bar(x + w / 2, hit_vals, w, label="Попадание (повторный, кэш)", color="#1a7f37")
    for bar, v in zip(b1, miss_vals):
        ax.text(bar.get_x() + bar.get_width() / 2, v + 0.8, f"{v:.1f} мс", ha="center", va="bottom", fontsize=9)
    for bar, v in zip(b2, hit_vals):
        ax.text(bar.get_x() + bar.get_width() / 2, v + 0.8, f"{v:.2f} мс", ha="center", va="bottom", fontsize=9)
    ax.set_title("GET /api/vacancies/analytics\n(промах vs попадание)")
    ax.set_ylabel("Медианное время ответа, мс")
    ax.set_xticks(x, [p[0] for p in providers])
    ax.set_ylim(0, max(miss_vals) * 1.25)
    ax.legend(frameon=False, fontsize=8.5)
    ax.grid(axis="y", linestyle="--", alpha=0.4)

    # Panel 2: wrk throughput (req/s) on /api/vacancies/analytics
    ax = axes[1]
    modes = [("Без кэша", "none", "#656d76"), ("Caffeine", "caffeine", "#0969da"), ("Redis", "redis", "#bf3989")]
    rps = [single[k]["wrk"]["analytics"]["requests_per_sec"] for _, k, _ in modes]
    bars = ax.bar([m[0] for m in modes], rps, color=[m[2] for m in modes], width=0.52)
    for bar, v in zip(bars, rps):
        ax.text(bar.get_x() + bar.get_width() / 2, v + max(rps) * 0.02, f"{v:,.0f}", ha="center", va="bottom", fontsize=9)
    ax.set_title("Пропускная способность wrk\n(GET /api/vacancies/analytics)")
    ax.set_ylabel("Запросов в секунду (req/s)")
    ax.set_ylim(0, max(rps) * 1.2)
    ax.grid(axis="y", linestyle="--", alpha=0.4)

    # Panel 3: Two instances — Instance 2 first request latency after Instance 1 warmed cache
    ax = axes[2]
    i1_first = [
        two["caffeine"]["analytics_sharing"]["inst1_first_ms"],
        two["redis"]["analytics_sharing"]["inst1_first_ms"],
    ]
    i2_first = [
        two["caffeine"]["analytics_sharing"]["inst2_first_ms"],
        two["redis"]["analytics_sharing"]["inst2_first_ms"],
    ]
    b1 = ax.bar(x - w / 2, i1_first, w, label="Инстанс 1 (1-й запрос)", color="#9a6700")
    b2 = ax.bar(x + w / 2, i2_first, w, label="Инстанс 2 (1-й запрос)", color="#0969da")
    for bar, v in zip(b1, i1_first):
        ax.text(bar.get_x() + bar.get_width() / 2, v + 0.8, f"{v:.1f} мс", ha="center", va="bottom", fontsize=9)
    for bar, v in zip(b2, i2_first):
        ax.text(bar.get_x() + bar.get_width() / 2, v + 0.8, f"{v:.1f} мс", ha="center", va="bottom", fontsize=9)
    ax.set_title("Два экземпляра сервиса\n(1-й запрос на Инстанс 2 после прогрева Инстанса 1)")
    ax.set_ylabel("Время ответа, мс")
    ax.set_xticks(x, ["Caffeine\n(локальный)", "Redis\n(общий)"])
    ax.set_ylim(0, max(i1_first + i2_first) * 1.25)
    ax.legend(frameon=False, fontsize=8.5)
    ax.grid(axis="y", linestyle="--", alpha=0.4)

    fig.tight_layout()
    out_path = EVIDENCE_DIR / "caching-comparison.png"
    fig.savefig(out_path, dpi=160, bbox_inches="tight")
    plt.close(fig)
    print(f"Saved chart: {out_path}")


if __name__ == "__main__":
    main()
