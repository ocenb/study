#!/usr/bin/env python3
import json
from pathlib import Path
import matplotlib.pyplot as plt
import numpy as np

EVIDENCE = Path(__file__).resolve().parent / "evidence"

with (EVIDENCE / "benchmark-results.jsonl").open() as f:
    bench_rows = [json.loads(line) for line in f if line.strip()]

with (EVIDENCE / "ram-probe.jsonl").open() as f:
    ram_rows = [json.loads(line) for line in f if line.strip()]

METHODS = ["raf", "channel", "mmap"]
LABELS = {
    "raf": "RandomAccessFile",
    "channel": "FileChannel +\nByteBuffer",
    "mmap": "MappedByteBuffer\n(mmap)",
}
LEGEND_LABELS = {
    "raf": "RandomAccessFile",
    "channel": "FileChannel + ByteBuffer",
    "mmap": "MappedByteBuffer (mmap)",
}
COLORS = {
    "raf": "#c05621",
    "channel": "#2b6cb0",
    "mmap": "#2f855a",
}
COUNTS = [10_000, 50_000, 100_000]
COUNT_LABELS = ["10 000\n(0,61 МиБ)", "50 000\n(3,05 МиБ)", "100 000\n(6,10 МиБ)"]

by_key = {(r["method"], r["count"]): r for r in bench_rows}
ram_by_method = {r["method"]: r for r in ram_rows}

plt.rcParams.update({
    "font.size": 10,
    "axes.titlesize": 11,
    "axes.labelsize": 10,
})


def annotate_bars(ax, bars, fmt="{:.1f}", offset=3):
    for bar in bars:
        h = bar.get_height()
        label = fmt.format(h).replace(".", ",")
        ax.annotate(
            label,
            xy=(bar.get_x() + bar.get_width() / 2, h),
            xytext=(0, offset),
            textcoords="offset points",
            ha="center",
            va="bottom",
            fontsize=8.5,
        )


# 1. Sequential write comparison (no sync vs with force/sync)
fig, axes = plt.subplots(1, 2, figsize=(12.2, 4.6), layout="constrained")
x = np.arange(len(COUNTS))
width = 0.25

for idx, (metric, title) in enumerate([
    ("write_nosync_p50_ms", "Последовательная запись (page cache, без force/sync)"),
    ("write_sync_total_p50_ms", "Последовательная запись с force() / FD.sync()"),
]):
    ax = axes[idx]
    for i, m in enumerate(METHODS):
        vals = [by_key[(m, c)][metric] for c in COUNTS]
        bars = ax.bar(x + (i - 1) * width, vals, width, label=LEGEND_LABELS[m], color=COLORS[m])
        annotate_bars(ax, bars, fmt="{:.2f}" if max(vals) < 15 else "{:.1f}")
    ax.set_title(title)
    ax.set_ylabel("Медиана (p50), мс (меньше — лучше)")
    ax.set_xticks(x, COUNT_LABELS)
    ax.set_ylim(0, max(by_key[(m, c)][metric] for m in METHODS for c in COUNTS) * 1.18)
    ax.grid(axis="y", alpha=0.25)
    ax.legend(frameon=False, loc="upper left")

fig.suptitle("Время последовательной записи 10 000 / 50 000 / 100 000 записей (64 байта/запись)", fontsize=12)
fig.savefig(EVIDENCE / "write-performance.png", dpi=160)
plt.close(fig)

# 2. Sequential read, Random read, Random update (100k dataset)
fig, axes = plt.subplots(1, 2, figsize=(12.2, 4.6), layout="constrained")

ax = axes[0]
for i, m in enumerate(METHODS):
    vals = [by_key[(m, c)]["read_seq_p50_ms"] for c in COUNTS]
    bars = ax.bar(x + (i - 1) * width, vals, width, label=LEGEND_LABELS[m], color=COLORS[m])
    annotate_bars(ax, bars, fmt="{:.1f}")
ax.set_title("Последовательное чтение всего файла + проверка CRC32")
ax.set_ylabel("Медиана (p50), мс (меньше — лучше)")
ax.set_xticks(x, COUNT_LABELS)
ax.set_ylim(0, max(by_key[(m, c)]["read_seq_p50_ms"] for m in METHODS for c in COUNTS) * 1.18)
ax.grid(axis="y", alpha=0.25)
ax.legend(frameon=False, loc="upper left")

ax = axes[1]
ops = [
    ("read_rand_p50_ms", "Случайное чтение\n(10 000 обращений)"),
    ("update_rand_nosync_p50_ms", "Обновление по смещению\n(10 000, без sync)"),
    ("update_rand_sync_p50_ms", "Обновление по смещению\n(10 000, с sync)"),
]
x2 = np.arange(len(ops))
for i, m in enumerate(METHODS):
    vals = [by_key[(m, 100_000)][op[0]] for op in ops]
    bars = ax.bar(x2 + (i - 1) * width, vals, width, label=LEGEND_LABELS[m], color=COLORS[m])
    annotate_bars(ax, bars, fmt="{:.1f}")
ax.set_title("Случайный доступ на файле из 100 000 записей (6,10 МиБ)")
ax.set_ylabel("Медиана (p50), мс (меньше — лучше)")
ax.set_xticks(x2, [op[1] for op in ops])
ax.set_ylim(0, max(by_key[(m, 100_000)][op[0]] for m in METHODS for op in ops) * 1.18)
ax.grid(axis="y", alpha=0.25)
ax.legend(frameon=False, loc="upper left")

fig.suptitle("Сравнение последовательного чтения и случайного доступа по смещению", fontsize=12)
fig.savefig(EVIDENCE / "read-random-performance.png", dpi=160)
plt.close(fig)

# 3. Memory usage comparison: 100k benchmark peak + 64 MiB RAM probe
fig, axes = plt.subplots(1, 2, figsize=(12.2, 4.6), layout="constrained")

ax = axes[0]
xm = np.arange(len(METHODS))
w = 0.25
heap_vals = [by_key[(m, 100_000)]["peak_heap_used_mb"] for m in METHODS]
mapped_vals = [by_key[(m, 100_000)]["peak_mapped_kb"] / 1024.0 for m in METHODS]
rss_vals = [by_key[(m, 100_000)]["peak_vm_hwm_kb"] / 1024.0 for m in METHODS]

b1 = ax.bar(xm - w, heap_vals, w, label="JVM Heap (пик used)", color="#3182ce")
b2 = ax.bar(xm, mapped_vals, w, label="BufferPool mapped (off-heap)", color="#38a169")
b3 = ax.bar(xm + w, rss_vals, w, label="OS VmHWM (пик RSS процесса)", color="#805ad5")
annotate_bars(ax, b1, fmt="{:.1f}")
annotate_bars(ax, b2, fmt="{:.1f}")
annotate_bars(ax, b3, fmt="{:.1f}")
ax.set_title("Бенчмарк 100 000 записей (многократные прогоны)")
ax.set_ylabel("Память, МиБ")
ax.set_xticks(xm, [LABELS[m] for m in METHODS])
ax.set_ylim(0, max(rss_vals) * 1.18)
ax.grid(axis="y", alpha=0.25)
ax.legend(frameon=False, loc="upper left")

ax = axes[1]
heap_delta = [ram_by_method[m]["heap_after_mb"] - ram_by_method[m]["heap_before_mb"] for m in METHODS]
rss_file_delta = [ram_by_method[m]["rss_file_delta_kb"] / 1024.0 for m in METHODS]
rss_total_delta = [ram_by_method[m]["rss_delta_kb"] / 1024.0 for m in METHODS]

b1 = ax.bar(xm - w, heap_delta, w, label="Прирост JVM Heap", color="#3182ce")
b2 = ax.bar(xm, rss_file_delta, w, label="Прирост RssFile (файловые стр.)", color="#38a169")
b3 = ax.bar(xm + w, rss_total_delta, w, label="Прирост общего VmRSS", color="#805ad5")
annotate_bars(ax, b1, fmt="{:.2f}")
annotate_bars(ax, b2, fmt="{:.1f}")
annotate_bars(ax, b3, fmt="{:.1f}")
ax.set_title("Проба RAM: однократное чтение файла 61,04 МиБ (1 млн записей)")
ax.set_ylabel("Прирост памяти, МиБ")
ax.set_xticks(xm, [LABELS[m] for m in METHODS])
ax.set_ylim(0, max(rss_total_delta) * 1.22)
ax.grid(axis="y", alpha=0.25)
ax.legend(frameon=False, loc="upper left")

fig.suptitle("Влияние способов файлового ввода-вывода на JVM Heap и физическую память (RAM / RSS)", fontsize=12)
fig.savefig(EVIDENCE / "memory-footprint.png", dpi=160)
plt.close(fig)

print("Charts generated successfully.")
