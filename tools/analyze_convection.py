#!/usr/bin/env python3
"""
Sanctuary Grove 3D Thermo-Fluid Research Analyzer (analyze_convection.py)
=========================================================================
Reads SolverDataExporter CSV snapshots (`temperature.csv` [x,y,z,T] and
`velocity.csv` [x,y,z,U,V,W]), computes Boussinesq thermal plume profiles,
convective heat flux <w'T'>, kinetic energy, and discrete divergence norms,
and optionally generates a 3-panel convection research figure (`--save --backend Agg`).
"""

import argparse
import csv
import math
import os
import site
import sys
from pathlib import Path

_user_site = site.getusersitepackages()
if isinstance(_user_site, str) and _user_site not in sys.path:
    sys.path.append(_user_site)


def generate_demo_csvs(target_dir: Path, n: int = 16, dx: float = 0.25):
    """Generates a physically consistent 3D Boussinesq rising thermal plume snapshot for self-testing."""
    import numpy as np

    target_dir.mkdir(parents=True, exist_ok=True)
    t_amb = 20.0
    T = np.full((n, n, n), t_amb, dtype=np.float32)
    U = np.zeros_like(T)
    V = np.zeros_like(T)
    W = np.zeros_like(T)

    cx, cy, cz = n * 0.5, n * 0.25, n * 0.5
    for z in range(1, n - 1):
        for y in range(1, n - 1):
            for x in range(1, n - 1):
                r2 = ((x - cx) ** 2 + (y - cy) ** 2 + (z - cz) ** 2) / 9.0
                if r2 < 1.0:
                    T[z, y, x] += 11.0 * (1.0 - 0.65 * r2)

    ax = 1.0 / (dx * dx)
    denom = 6.0 * ax
    omega = 1.52
    dt = 0.016
    beta = 0.085
    gy = -9.81

    for _ in range(12):
        V[1:-1, 1:-1, 1:-1] += -beta * (T[1:-1, 1:-1, 1:-1] - t_amb) * gy * dt
        U[:, :, 0] = 0.0; U[:, :, -1] = 0.0
        V[:, 0, :] = 0.0; V[:, -1, :] = 0.0
        W[0, :, :] = 0.0; W[-1, :, :] = 0.0

        div = (
            (U[1:-1, 1:-1, 2:] - U[1:-1, 1:-1, :-2])
            + (V[1:-1, 2:, 1:-1] - V[1:-1, :-2, 1:-1])
            + (W[2:, 1:-1, 1:-1] - W[:-2, 1:-1, 1:-1])
        ) / (2.0 * dx)

        P = np.zeros_like(T)
        for _it in range(28):
            for parity in (0, 1):
                for z in range(1, n - 1):
                    for y in range(1, n - 1):
                        xs = 1 + ((z + y + 1 + parity) & 1)
                        P_slice = (
                            -div[z - 1, y - 1, xs - 1 :: 2]
                            + ax * (
                                P[z, y, xs + 1 : n : 2]
                                + P[z, y, xs - 1 : n - 2 : 2]
                                + P[z, y + 1, xs : n - 1 : 2]
                                + P[z, y - 1, xs : n - 1 : 2]
                                + P[z + 1, y, xs : n - 1 : 2]
                                + P[z - 1, y, xs : n - 1 : 2]
                            )
                        ) / denom
                        P[z, y, xs : n - 1 : 2] += omega * (P_slice - P[z, y, xs : n - 1 : 2])
            P[:, :, 0] = P[:, :, 1]; P[:, :, -1] = P[:, :, -2]
            P[:, 0, :] = P[:, 1, :]; P[:, -1, :] = P[:, -2, :]
            P[0, :, :] = P[1, :, :]; P[-1, :, :] = P[-2, :, :]

        U[1:-1, 1:-1, 1:-1] -= (P[1:-1, 1:-1, 2:] - P[1:-1, 1:-1, :-2]) / (2.0 * dx)
        V[1:-1, 1:-1, 1:-1] -= (P[1:-1, 2:, 1:-1] - P[1:-1, :-2, 1:-1]) / (2.0 * dx)
        W[1:-1, 1:-1, 1:-1] -= (P[2:, 1:-1, 1:-1] - P[:-2, 1:-1, 1:-1]) / (2.0 * dx)
        U[:, :, 0] = 0.0; U[:, :, -1] = 0.0
        V[:, 0, :] = 0.0; V[:, -1, :] = 0.0
        W[0, :, :] = 0.0; W[-1, :, :] = 0.0

    t_path = target_dir / "temperature.csv"
    v_path = target_dir / "velocity.csv"
    with t_path.open("w", encoding="utf-8", newline="") as tf:
        tw = csv.writer(tf)
        for z in range(n):
            for y in range(n):
                for x in range(n):
                    tw.writerow([x, y, z, f"{float(T[z, y, x]):.5f}"])
    with v_path.open("w", encoding="utf-8", newline="") as vf:
        vw = csv.writer(vf)
        for z in range(n):
            for y in range(n):
                for x in range(n):
                    vw.writerow([x, y, z, f"{float(U[z, y, x]):.6f}", f"{float(V[z, y, x]):.6f}", f"{float(W[z, y, x]):.6f}"])
    return t_path, v_path


def load_fields(export_dir: Path):
    import numpy as np

    t_path = export_dir / "temperature.csv"
    v_path = export_dir / "velocity.csv"
    if not t_path.is_file() or not v_path.is_file():
        raise FileNotFoundError(f"Expected temperature.csv and velocity.csv inside {export_dir}")

    t_rows = []
    max_x = max_y = max_z = 0
    with t_path.open("r", encoding="utf-8") as f:
        for row in csv.reader(f):
            if not row or row[0].startswith("#") or row[0].lower() == "x":
                continue
            x, y, z = int(row[0]), int(row[1]), int(row[2])
            val = float(row[3])
            max_x = max(max_x, x)
            max_y = max(max_y, y)
            max_z = max(max_z, z)
            t_rows.append((x, y, z, val))

    sx, sy, sz = max_x + 1, max_y + 1, max_z + 1
    T = np.zeros((sz, sy, sx), dtype=np.float32)
    for x, y, z, val in t_rows:
        T[z, y, x] = val

    U = np.zeros((sz, sy, sx), dtype=np.float32)
    V = np.zeros((sz, sy, sx), dtype=np.float32)
    W = np.zeros((sz, sy, sx), dtype=np.float32)
    with v_path.open("r", encoding="utf-8") as f:
        for row in csv.reader(f):
            if not row or row[0].startswith("#") or row[0].lower() == "x":
                continue
            x, y, z = int(row[0]), int(row[1]), int(row[2])
            U[z, y, x] = float(row[3])
            V[z, y, x] = float(row[4])
            W[z, y, x] = float(row[5])

    return T, U, V, W


def main():
    parser = argparse.ArgumentParser(description="Analyze Sanctuary Grove 3D Thermo-Fluid CSV Exports")
    parser.add_argument("--dir", type=str, default="SolverExports", help="Directory containing temperature.csv & velocity.csv")
    parser.add_argument("--cell-size", type=float, default=0.25, help="Grid cell spacing in meters (default: 0.25)")
    parser.add_argument("--backend", type=str, default="", help="Matplotlib backend override (e.g. Agg)")
    parser.add_argument("--save", action="store_true", help="Save convection summary figure PNG to export directory")
    parser.add_argument("--out", type=str, default="", help="Explicit output PNG path when --save is set")
    parser.add_argument("--demo", action="store_true", help="Generate synthetic 3D Boussinesq plume CSVs in --dir before analysis")
    args = parser.parse_args()

    export_dir = Path(args.dir)
    if args.demo:
        generate_demo_csvs(export_dir, n=16, dx=args.cell_size)

    T, U, V, W = load_fields(export_dir)
    sz, sy, sx = T.shape
    dx = max(1e-4, args.cell_size)

    import numpy as np

    speed = np.sqrt(U ** 2 + V ** 2 + W ** 2)
    t_mean = float(np.mean(T))
    t_max = float(np.max(T))
    t_min = float(np.min(T))
    v_mean = float(np.mean(speed))
    v_max = float(np.max(speed))
    upward_flux = float(np.mean((T - t_min) * V))

    div_interior = (
        (U[1:-1, 1:-1, 2:] - U[1:-1, 1:-1, :-2])
        + (V[1:-1, 2:, 1:-1] - V[1:-1, :-2, 1:-1])
        + (W[2:, 1:-1, 1:-1] - W[:-2, 1:-1, 1:-1])
    ) / (2.0 * dx)
    rms_div = float(np.sqrt(np.mean(div_interior ** 2)))

    print("=== Sanctuary Grove Thermo-Fluid Convection Summary ===")
    print(f"Grid:            {sx} x {sy} x {sz} ({sx * sy * sz} cells, dx={dx:.3f} m)")
    print(f"Temperature:     avg={t_mean:.3f} C | min={t_min:.3f} C | max={t_max:.3f} C")
    print(f"Velocity |v|:    avg={v_mean:.5f} m/s | max={v_max:.5f} m/s")
    print(f"Convective Flux: <(T - T_amb) * V> = {upward_flux:.6f} K*m/s")
    print(f"Incompressibility RMS(nabla . u):  = {rms_div:.6f} 1/s")
    h_path = export_dir / "humidity.csv"
    if h_path.is_file():
        rh_vals = []
        lad_vals = []
        with h_path.open("r", encoding="utf-8") as hf:
            for row in csv.reader(hf):
                if len(row) >= 6 and not row[0].startswith("#"):
                    rh_vals.append(float(row[4]))
                    lad_vals.append(float(row[5]))
        if rh_vals:
            print(f"Relative Humid:  avg={sum(rh_vals)/len(rh_vals)*100.0:.2f} % | maxLAD={max(lad_vals):.3f} m^2/m^3")
    l_path = export_dir / "energy_ledger.json"
    if l_path.is_file():
        import json as _json
        led = _json.loads(l_path.read_text(encoding="utf-8"))
        print(f"Energy Ledger:   E_in={led.get('totalEnergyInJ', 0.0):.2f} J | E_out={led.get('totalEnergyOutJ', 0.0):.2f} J | dE={led.get('deltaStoredJ', 0.0):.2f} J | E_err={led.get('energyErrorJ', 0.0):+.4f} J (flagged={led.get('integrityFlagged', False)})")

    if args.save:
        out_png = Path(args.out) if args.out else (export_dir / "convection_analysis.png")
        out_png.parent.mkdir(parents=True, exist_ok=True)
        try:
            if args.backend:
                import matplotlib
                matplotlib.use(args.backend)
            import matplotlib.pyplot as plt

            mid_z = sz // 2
            fig, axs = plt.subplots(1, 3, figsize=(13.5, 4.2))
            fig.patch.set_facecolor("#061317")

            im0 = axs[0].imshow(T[mid_z, :, :], origin="lower", cmap="inferno", aspect="equal")
            axs[0].set_title(f"Mid-Plane Temperature T (z={mid_z})", color="#E2F4F7", fontsize=10)
            axs[0].set_xlabel("x cell", color="#9CC2C9")
            axs[0].set_ylabel("y (vertical) cell", color="#9CC2C9")
            plt.colorbar(im0, ax=axs[0], fraction=0.046, pad=0.04)

            yy, xx = np.mgrid[0:sy, 0:sx]
            axs[1].set_facecolor("#091C21")
            axs[1].quiver(xx, yy, U[mid_z, :, :], V[mid_z, :, :], speed[mid_z, :, :], cmap="cool", scale=None)
            axs[1].set_title("Buoyant Plume Velocity (U, V)", color="#E2F4F7", fontsize=10)
            axs[1].set_xlabel("x cell", color="#9CC2C9")
            axs[1].set_ylabel("y cell", color="#9CC2C9")

            y_axis = np.arange(sy) * dx
            t_prof = np.mean(T, axis=(0, 2))
            v_prof = np.mean(V, axis=(0, 2))
            axs[2].set_facecolor("#091C21")
            axs[2].plot(t_prof, y_axis, color="#FF9E5E", linewidth=2.0, label="Mean T(y) [°C]")
            ax2b = axs[2].twiny()
            ax2b.plot(v_prof, y_axis, color="#33D6FF", linewidth=1.8, linestyle="--", label="Mean V(y) [m/s]")
            axs[2].set_title("Vertical Plume Profiles", color="#E2F4F7", fontsize=10)
            axs[2].set_ylabel("Elevation y [m]", color="#9CC2C9")
            axs[2].set_xlabel("Temperature [°C]", color="#FF9E5E")
            ax2b.set_xlabel("Upward V [m/s]", color="#33D6FF")

            for ax in (axs[0], axs[1], axs[2], ax2b):
                ax.tick_params(colors="#B8DCE0", labelsize=8)

            plt.tight_layout()
            fig.savefig(out_png, dpi=140, facecolor=fig.get_facecolor())
            plt.close(fig)
        except ImportError:
            from PIL import Image, ImageDraw

            img_w, img_h = 1350, 420
            img = Image.new("RGB", (img_w, img_h), (6, 19, 23))
            draw = ImageDraw.Draw(img)
            mid_z = sz // 2
            t_slice = T[mid_z, :, :]
            u_slice = U[mid_z, :, :]
            v_slice = V[mid_z, :, :]
            s_slice = speed[mid_z, :, :]
            t_span = max(1e-4, float(np.max(t_slice) - np.min(t_slice)))
            s_max = max(1e-4, float(np.max(s_slice)))

            panel_w, panel_h = 370, 316
            top_y = 58
            p0_x, p1_x, p2_x = 36, 488, 940
            for px, title in (
                (p0_x, f"Mid-Plane Temperature T (z={mid_z})"),
                (p1_x, "Buoyant Plume Velocity (U, V)"),
                (p2_x, "Vertical Plume Profiles T(y) & V(y)"),
            ):
                draw.rectangle([px, top_y, px + panel_w, top_y + panel_h], fill=(9, 28, 33), outline=(34, 92, 102), width=2)
                draw.text((px + 6, 28), title, fill=(226, 244, 247))

            # Panel 0: Smooth bilinear-interpolated Temperature field + Inferno colorbar
            t_min_s = float(np.min(t_slice))
            yy_f = np.linspace(sy - 1, 0, panel_h, dtype=np.float32)
            xx_f = np.linspace(0, sx - 1, panel_w, dtype=np.float32)
            y0 = np.floor(yy_f).astype(np.int32)
            x0 = np.floor(xx_f).astype(np.int32)
            y1 = np.minimum(y0 + 1, sy - 1)
            x1 = np.minimum(x0 + 1, sx - 1)
            fy = (yy_f - y0)[:, None]
            fx = (xx_f - x0)[None, :]
            t_interp = (
                t_slice[np.ix_(y0, x0)] * (1.0 - fy) * (1.0 - fx)
                + t_slice[np.ix_(y0, x1)] * (1.0 - fy) * fx
                + t_slice[np.ix_(y1, x0)] * fy * (1.0 - fx)
                + t_slice[np.ix_(y1, x1)] * fy * fx
            )
            norm0 = np.clip((t_interp - t_min_s) / t_span, 0.0, 1.0)
            rgb0 = np.zeros((panel_h, panel_w, 3), dtype=np.uint8)
            rgb0[:, :, 0] = np.clip(18 + 237 * np.power(norm0, 0.72), 0, 255).astype(np.uint8)
            rgb0[:, :, 1] = np.clip(12 + 198 * np.power(np.maximum(0.0, norm0 - 0.18), 1.15), 0, 255).astype(np.uint8)
            rgb0[:, :, 2] = np.clip(48 + 160 * np.sin(norm0 * math.pi * 1.15), 0, 255).astype(np.uint8)
            img.paste(Image.fromarray(rgb0, mode="RGB"), (p0_x, top_y))

            cb_x = p0_x + panel_w + 10
            for cy_off in range(panel_h):
                cn = 1.0 - (cy_off / max(1, panel_h - 1))
                cr = int(min(255, 18 + 237 * (cn ** 0.72)))
                cg = int(min(255, 12 + 198 * (max(0.0, cn - 0.18) ** 1.15)))
                cb = int(min(255, 48 + 160 * math.sin(cn * math.pi * 1.15)))
                draw.line([cb_x, top_y + cy_off, cb_x + 14, top_y + cy_off], fill=(cr, cg, cb))
            draw.rectangle([cb_x, top_y, cb_x + 14, top_y + panel_h], outline=(76, 132, 142))
            draw.text((cb_x + 18, top_y), f"{t_min_s + t_span:.1f}C", fill=(232, 248, 248))
            draw.text((cb_x + 18, top_y + panel_h - 12), f"{t_min_s:.1f}C", fill=(156, 194, 201))

            # Panel 1: Coordinate grid + speed-colored quiver arrows
            cell_w = panel_w / max(1, sx)
            cell_h = panel_h / max(1, sy)
            for gx in range(1, sx, 2):
                x_line = p1_x + gx * cell_w
                draw.line([x_line, top_y, x_line, top_y + panel_h], fill=(16, 46, 54), width=1)
            for gy in range(1, sy, 2):
                y_line = top_y + gy * cell_h
                draw.line([p1_x, y_line, p1_x + panel_w, y_line], fill=(16, 46, 54), width=1)
            for y_i in range(sy):
                for x_i in range(sx):
                    cx = p1_x + (x_i + 0.5) * cell_w
                    cy = top_y + panel_h - (y_i + 0.5) * cell_h
                    spd_n = min(1.0, float(s_slice[y_i, x_i]) / s_max)
                    vx = float(u_slice[y_i, x_i]) / s_max
                    vy = float(v_slice[y_i, x_i]) / s_max
                    ex = cx + vx * cell_w * 0.62
                    ey = cy - vy * cell_h * 0.62
                    col = (
                        int(45 + 205 * spd_n),
                        int(195 + 45 * (1.0 - spd_n)),
                        int(255 - 120 * spd_n),
                    )
                    draw.line([cx, cy, ex, ey], fill=col, width=2)
                    if spd_n > 0.08:
                        draw.ellipse([ex - 1.5, ey - 1.5, ex + 1.5, ey + 1.5], fill=(247, 235, 210))

            # Panel 2: Vertical Plume Profiles with gridlines, markers & legend
            for gi in range(1, 5):
                gy = top_y + (gi / 5.0) * panel_h
                gx = p2_x + (gi / 5.0) * panel_w
                draw.line([p2_x, gy, p2_x + panel_w, gy], fill=(18, 52, 60), width=1)
                draw.line([gx, top_y, gx, top_y + panel_h], fill=(18, 52, 60), width=1)
            t_prof = np.mean(T, axis=(0, 2))
            v_prof = np.mean(V, axis=(0, 2))
            tp_min, tp_max = float(np.min(t_prof)), float(np.max(t_prof))
            tp_span = max(1e-4, tp_max - tp_min)
            vp_min, vp_max = float(np.min(v_prof)), float(np.max(v_prof))
            vp_span = max(1e-4, vp_max - vp_min)
            t_pts = []
            v_pts = []
            for y_i in range(sy):
                py = top_y + panel_h - ((y_i + 0.5) / max(1, sy)) * panel_h
                tx = p2_x + 24 + ((float(t_prof[y_i]) - tp_min) / tp_span) * (panel_w - 48)
                vx = p2_x + 24 + ((float(v_prof[y_i]) - vp_min) / vp_span) * (panel_w - 48)
                t_pts.append((tx, py))
                v_pts.append((vx, py))
            if len(t_pts) >= 2:
                draw.line(t_pts, fill=(255, 158, 94), width=3)
                draw.line(v_pts, fill=(51, 214, 255), width=3)
                for tx, py in t_pts:
                    draw.ellipse([tx - 2.5, py - 2.5, tx + 2.5, py + 2.5], fill=(255, 190, 120))
                for vx, py in v_pts:
                    draw.ellipse([vx - 2.5, py - 2.5, vx + 2.5, py + 2.5], fill=(125, 232, 255))
            draw.text((p2_x + 12, top_y + 8), "T(y) [C]", fill=(255, 158, 94))
            draw.text((p2_x + 92, top_y + 8), "V(y) [m/s]", fill=(51, 214, 255))
            draw.text((p2_x + 12, top_y + panel_h + 6), f"Elev 0..{(sy - 1) * dx:.1f}m", fill=(156, 194, 201))

            img.save(out_png, format="PNG")
        print(f"Saved convection figure: {out_png}")


if __name__ == "__main__":
    main()
