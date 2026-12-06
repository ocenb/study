#!/usr/bin/env python3
"""Plot REST + Polling vs WebSocket comparison charts from delivery-metrics.json."""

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
    data = json.loads((EVIDENCE_DIR / "delivery-metrics.json").read_text(encoding="utf-8"))
    by_name = {s["scenario"]: s for s in data["summaries"]}

    modes = [
        ("REST + Polling\n(500 мс)", "polling_0ms", "polling_5000ms", "#0969da"),
        ("WebSocket\n(новое соед.)", "ws_new_0ms", "ws_new_5000ms", "#1a7f37"),
        ("WebSocket\n(открытое соед.)", "ws_reused_0ms", "ws_reused_5000ms", "#2da44e"),
    ]

    fig, axes = plt.subplots(1, 3, figsize=(14.5, 4.6), dpi=160)
    x = np.arange(2)
    width = 0.24
    labels_x = ["Задержка 0 мс", "Задержка 5 000 мс"]

    # Panel 1: HTTP requests
    ax = axes[0]
    for i, (label, k0, k5, color) in enumerate(modes):
        vals = [by_name[k0]["http_requests_median"], by_name[k5]["http_requests_median"]]
        bars = ax.bar(x + (i - 1) * width, vals, width, label=label, color=color)
        for bar, v in zip(bars, vals):
            ax.text(bar.get_x() + bar.get_width() / 2, v + 0.25, str(v), ha="center", va="bottom", fontsize=9)
    ax.set_title("HTTP-запросы за операцию")
    ax.set_ylabel("Количество HTTP-запросов")
    ax.set_xticks(x, labels_x)
    ax.set_ylim(0, max(by_name["polling_5000ms"]["http_requests_median"] * 1.22, 5))
    ax.grid(axis="y", linestyle="--", alpha=0.4)

    # Panel 2: Wire bytes (DevTools Network)
    ax = axes[1]
    for i, (label, k0, k5, color) in enumerate(modes):
        vals = [by_name[k0]["wire_bytes_median"] / 1024.0, by_name[k5]["wire_bytes_median"] / 1024.0]
        bars = ax.bar(x + (i - 1) * width, vals, width, label=label, color=color)
        for bar, v in zip(bars, vals):
            ax.text(bar.get_x() + bar.get_width() / 2, v + 0.12, f"{v:.2f}", ha="center", va="bottom", fontsize=8.5)
    ax.set_title("Сетевой трафик (DevTools Network)")
    ax.set_ylabel("Передано данных, КиБ")
    ax.set_xticks(x, labels_x)
    ax.set_ylim(0, (by_name["polling_5000ms"]["wire_bytes_median"] / 1024.0) * 1.25)
    ax.grid(axis="y", linestyle="--", alpha=0.4)

    # Panel 3: Delivery overhead (client - server, ms)
    ax = axes[2]
    for i, (label, k0, k5, color) in enumerate(modes):
        vals = [by_name[k0]["delivery_overhead_ms_median"], by_name[k5]["delivery_overhead_ms_median"]]
        bars = ax.bar(x + (i - 1) * width, vals, width, label=label, color=color)
        for bar, v in zip(bars, vals):
            ax.text(bar.get_x() + bar.get_width() / 2, max(v, 0) + 12, f"{v:.0f}", ha="center", va="bottom", fontsize=8.5)
    ax.set_title("Накладная задержка доставки (клиент − сервер)")
    ax.set_ylabel("Задержка доставки, мс")
    ax.set_xticks(x, labels_x)
    max_ov = max(by_name["polling_0ms"]["delivery_overhead_ms_median"], by_name["polling_5000ms"]["delivery_overhead_ms_median"])
    ax.set_ylim(0, max(max_ov * 1.25, 600))
    ax.grid(axis="y", linestyle="--", alpha=0.4)

    handles, labels = axes[0].get_legend_handles_labels()
    fig.legend(handles, labels, loc="upper center", ncol=3, frameon=False, bbox_to_anchor=(0.5, 1.03))
    fig.tight_layout(rect=[0, 0, 1, 0.91])
    out_path = EVIDENCE_DIR / "polling-vs-websocket.png"
    fig.savefig(out_path, dpi=160, bbox_inches="tight")
    plt.close(fig)
    print(f"Saved chart: {out_path}")


if __name__ == "__main__":
    main()
