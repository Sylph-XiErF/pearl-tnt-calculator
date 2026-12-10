# 珍珠上炸计算器 · pearl-tnt-calculator

> **下载**：见 [Releases](https://github.com/Sylph-XiErF/pearl-tnt-calculator/releases)——完整版（含布局预览）/ lite 版（纯计算），双击即用，不需要装运行库。

Minecraft Java 版的「上炸珍珠 TNT 布局查找器」。输入珍珠的坐标与动量，穷举 TNT 的像素偏移、数量与爆炸 tick，
算出能让珍珠**平射**到目标高度的那几组 TNT 布局。

用 Rust 重写（界面 egui，单文件 exe，无运行库依赖），物理与判定口径与 QQDT 的 Java 原工具逐位对拍过。

- 产物：`pearl-tnt-calculator.exe`（完整版，含布局预览） / lite 版（纯计算，不探 java）
- 版本：v1.2.1

## 功能

| 项 | 说明 |
| --- | --- |
| 模式 | 单次上炸（一组 TNT）／双次上炸（两组 TNT，同一 tick 爆炸） |
| 两组同高 | 勾选后两组 TNT 的 Y 偏移必须相同；不勾选可以一高一低 |
| MC 版本 | `1.20.5 之前` / `1.20.5 ~ 1.21.1` / `1.21.2+`（三套运动公式） |
| 偏移方块筛选 | 按「16 − 方块碰撞」限制可用的 x/z 偏移；付 9.5 半像素一档（需勾「允许锁链」） |
| 算法 | 三档可选（见下），另有「暴力验证」档 |
| AVX2 | 单次上炸的模拟四路并行（`f64` 逐位一致，只是更快；默认开，需 1.21.2+） |
| 结果 | 表格可排序、复制全部、导出/导入 TXT |
| 详情 | 单条结果的 tick、偏移、数量、偏差、落点 y；可算「TNT 全在同一侧」时珍珠的水平飞行距离 |
| 布局预览 | 选中一条结果 → 生成 `.litematic` → 调内置渲染器 jar 出四个角度的等轴测图（lite 版无此项） |
| 主题 | 跟随系统 / 亮色 / 暗色，只对本次运行生效，不落盘 |

界面固定几处口径：Y 以「爆炸瞬间珍珠 Y 的整数部分」为 0、**向下为正**，所以不需要填地板高度；
X/Z 的偏移按 16 分格，显示为 `偏移/16 − 0.49` 对应的 TNT 中心。

## 物理模型

口径已对着 MC 1.21.2 源码核对：

- 爆炸：`距离 = |珍珠底心 − TNT 爆心|`，`衰减 = 1 − 距离/8`，
  方向取 `归一化(珍珠眼 − 爆心)`，每个 TNT 贡献 `衰减 × 方向.y`，同一 tick 线性叠加。
- TNT 爆心 = TNT 底部中心 `+ 0.0625 × 0.98`（`PrimedTnt#explode`）。
- 珍珠眼部高度 = `0.25 × 0.85`。

这几个常量在游戏里是 **float**，代码里保留 float 精度后再提升为 `f64`
（`0.06125f32 as f64`、`0.2125f32 as f64`，TNT 半宽 `0.49f32`）。
不要改成「更精确」的 double 字面量——那是另一套数值，会和游戏、和原工具差出 1e-9 量级。

运动积分按版本分三套：

```
1.21.2+          v = (v − 0.03) × 0.99 ;  y = y + v          （f64）
1.20.5 ~ 1.21.1  y = y + v ;  v = v × 0.99 − 0.03            （f32 语义）
1.20.5 之前      y = y + v ;  v = v × 0.99 − 0.03            （f64）
```

## 像素口径

- X/Z：沿用 QQDT 版，`TNT 中心 = 偏移/16 − 0.49`。
  星海脚本里的水平 `i` 与这里的 `x` 差 16（`x = i + 16`）。
- Y：用星海口径，以「爆炸瞬间珍珠 Y 的整数部分」为 0、向下为正，
  即 `y = 16 × (floor(珍珠Y) − TNT 底部 Y)`，就是脚本里的 `j`。
  搜索时填「Y 最大偏移像素」= 最多比 floor(珍珠Y) 低多少像素。
- 一组 = 对角对称的两簇（单次 2 簇、双次 4 簇），旋转/镜像重复与「偏移减 16 后为 −1/−2/−6」
  的位置固定排除。

## 算法

`Params::algo` 四档，结果精度一致，只是找得快慢不同：

| 档 | 做法 |
| --- | --- |
| 0 | v1.1.0 原算法（±2 配对窗），最慢，留作基线 |
| 1 | v1.2.0：闭式解抽出目标 tick（`alpha_cap` 个），容差配对，全程模拟 |
| 2 | v1.2.0α（默认）：两段式，只模拟打分最好的前 `alpha_keep` 个伙伴，配合下界剪枝 |
| 3 | 暴力全枚举（验证用） |

下界剪枝：模拟前先算 `L = |v_after − 最近目标| − ε`（ε = 4.3e-11），超过堆内第 N 名就直接跳过。
`L` 必须用完整目标集算，只用抽稀后的子集算就不再是下界。

AVX2（`sim4_avx2`，4 路 `f64`）只在单次上炸路径生效，与标量结果逐位一致。
`--bench-sim` 可以跑一遍标量/向量对拍。

三个开发者参数（`keep` / `span` / `tcap`）在界面里的浮窗滑块上调，**不落盘**。

## 构建

需要 Rust（`x86_64-pc-windows-gnu` 工具链）和 `windres.exe`（MinGW-w64 的 `bin`，用来把图标编进 `.rsrc`）。

```cmd
build.cmd
```

或者手动：

```pwsh
$env:PATH = "$HOME\.cargo\bin;<mingw64>\bin;$env:PATH"
$env:TMP = "$PWD\target\tmp"; $env:TEMP = $env:TMP    # gcc 默认临时目录可能不可写
$env:RUSTFLAGS = "-C target-feature=+crt-static"
cargo build --release --offline
```

产物：`target/release/pearl-tnt-calculator.exe`。

lite 版：构建前设 `PEARL_LITE=1`（`build.rs` 会 `cfg(pearl_lite)`），
去掉布局预览与 java 探测、不内嵌渲染资源，体积小一截，计算与导入导出完全一致。

## 命令行

图形界面之外有一套无界面入口，方便批量跑与对拍：

```
pearl-tnt-calculator.exe --cli mode=double same_y=1 ver=2 pearlY=94.98 pearlV=1 \
    destY=250 err=0 t0=3 t1=58 minxz=21 maxxz=64 maxy=16 maxcnt=16 out=20 algo=2
```

| 键 | 含义 |
| --- | --- |
| `mode` | `single` / `double` |
| `same_y` | 1 = 双次两组必须同高 |
| `ver` | 0 = 1.20.5 之前、1 = 1.20.5~1.21.1、2 = 1.21.2+ |
| `pearlY` `pearlV` | 珍珠 Y 与竖直速度 |
| `destY` `err` | 目标 TNT 的 Y 与允许误差 |
| `tc` | 目标 TNT 数量 |
| `t0` `t1` | 爆炸 tick 范围 |
| `minxz` `maxxz` `maxy` | 偏移搜索范围（像素） |
| `maxcnt` `mink` `maxk` | 每簇 TNT 上限、动能下限/上限 |
| `negy` | 1 = 允许负 Y 偏移 |
| `chain` | 1 = 启用半像素（锁链）档 |
| `algo` `keep` `span` `tcap` | 算法档与开发者参数 |
| `avx` `thr` | 1 = 开 AVX2；线程数 |
| `hmod` `vmod` | 允许的偏移取值（逗号分隔，按 16 取模） |
| `out` | 输出条数 |

其它子命令：

```
pearl-tnt-calculator.exe --bench-sim 200000        # 标量 / AVX2 对拍
pearl-tnt-calculator.exe --import-check dump.txt   # 检查导入解析
pearl-tnt-calculator.exe --render-litematic IN OUT ROT SLANT   # 单测渲染链路
```

## 与原始 Java 引擎的对拍

`tools/java/Harness.java` 是把原 `AdvancedTNTSearchGUI.java` 的 `SearchEngine` 抽出来、
去掉 Swing 后的同一份代码。两边用同一组参数跑：

```
$ ./pearl-tnt-calculator --cli mode=single ver=2 pearlY=94.98 pearlV=0.1 destY=245.5 ...
t=3 g1=21,8,21,6 total=3.185855762196 dist=4.331580938810 y=245.517169061190 at=85
$ java Harness mode=single ... (同样的参数)
t=3 g1=21,8,21,6 total=3.185855770173 dist=4.331580480394 y=245.517169514838 at=85
```

差异只在 1e-9 量级（Java 用 float 常量、Rust 用 double 运算）以及左右镜像的书写顺序。
双次模式（同高 / 不同高）同样对齐。

## 目录

```
src/core.rs       物理 + 搜索（三版本公式、候选生成、三档算法、下界剪枝、AVX2）
src/blocks.rs     方块碰撞 → 偏移 的映射表
src/litematic.rs  .litematic 投影生成
src/renderer.rs   调渲染器 jar 出 PNG（lite 版编译时剔除）
src/java.rs       找本机 java
src/main.rs       egui 界面 + CLI
assets/           图标、渲染器 jar、裁剪后的原版资源包、图标用的 3 张 16×16 贴图
tools/            prune_pack.py（裁剪资源包）、make_icon.py（生成图标）、java/Harness.java
```

## 第三方资源与版权

- `assets/litematic-standalone-renderer-0.2.8-entities.jar`：第三方 litematic 渲染器（0.2.8 实体版），
  仅用于把生成的投影渲染成预览图。
- `assets/minecraft-min.zip`：从 Minecraft 原版资源包裁剪出的最小包（23 种方块的 blockstates / models / textures），
  由 `tools/prune_pack.py` 从本地客户端 jar 重新生成。Minecraft 资源版权归 Mojang / Microsoft，这里只作渲染预览用。
- `assets/tex/*.png`：同样的原版贴图，仅用于重新生成图标。
- 本项目自身代码以 MIT 协议发布（见 `LICENSE`），**不覆盖**上述第三方资源。

## 致谢

QQDT1794 · CNLizii233 · Sea_Of_StarSSS · MliroLirrorsIngenuity · Lemon_miaow · FLYEMOJI

作者：Sylph_XiErF
