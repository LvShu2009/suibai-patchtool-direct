package com.lvshu.build;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 补丁页：游戏信息、安装入口、补丁列表。 */
public class PatchPane implements Pane {

    private final Host host;
    private final Ui ui;
    private final ScrollView root;
    private final LinearLayout box;
    private final LinearLayout listBox;
    private final TextView info;

    public PatchPane(Host host) {
        this.host = host;
        this.ui = host.ui();

        root = ui.scroller();
        box = ui.column();
        root.addView(box);

        box.addView(ui.title("补丁"));
        TextView sub = ui.sub("把补丁铺进游戏的热更目录；装之前会自动备份原文件，可随时还原。");
        sub.setPadding(0, ui.dp(6), 0, ui.dp(12));
        box.addView(sub);

        info = ui.mono("");
        info.setPadding(0, ui.dp(4), 0, ui.dp(10));
        box.addView(info);

        // 纯本地版：只保留从本地文件导入补丁包，无联网下载入口。
        android.widget.Button zipBtn = ui.primary("导入补丁包", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickZip();
            }
        });
        LinearLayout.LayoutParams zipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(46));
        zipLp.topMargin = ui.dp(8);
        box.addView(zipBtn, zipLp);

        android.widget.Button allBtn = ui.primary("▶ 一键安装所有补丁", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                installAll();
            }
        });
        LinearLayout.LayoutParams allLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(46));
        allLp.topMargin = ui.dp(8);
        box.addView(allBtn, allLp);

        LinearLayout row2 = new LinearLayout(host.act());
        row2.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.Button fileBtn = ui.ghost("装单个文件", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickSingle();
            }
        });
        android.widget.Button launchBtn = ui.ghost("启动游戏", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchGame();
            }
        });
        row2.addView(fileBtn, new LinearLayout.LayoutParams(0, ui.dp(46), 1f));
        LinearLayout.LayoutParams r2 = new LinearLayout.LayoutParams(0, ui.dp(46), 1f);
        r2.leftMargin = ui.dp(8);
        row2.addView(launchBtn, r2);
        box.addView(row2, ui.mtop(ui.dp(46)));

        // 维护工具：回滚/清理备份（不调用 Shizuku/SU）
        box.addView(ui.section("维护"));
        LinearLayout maint = new LinearLayout(host.act());
        maint.setOrientation(LinearLayout.HORIZONTAL);
        android.widget.Button clearBak = ui.ghost("清理备份", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClearBackups();
            }
        });
        android.widget.Button histBtn = ui.ghost("安装历史 / 回滚", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showHistory();
            }
        });
        maint.addView(clearBak, new LinearLayout.LayoutParams(0, ui.dp(44), 1f));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, ui.dp(44), 1f);
        mp.leftMargin = ui.dp(8);
        maint.addView(histBtn, mp);
        box.addView(maint, ui.mtop(ui.dp(42)));

        box.addView(ui.section("补丁列表（" + Paths.patchDir(host.act()) + "）"));
        listBox = new LinearLayout(host.act());
        listBox.setOrientation(LinearLayout.VERTICAL);
        box.addView(listBox);

        refresh();
    }

    @Override
    public View view() {
        return root;
    }

    @Override
    public void onShow() {
        refresh();
    }

    private void refresh() {
        if (listBox == null) {
            return;
        }
        final String pkg = host.gamePkg();
        String mode = host.engine().accessMode(pkg);
        File gameDir = new File(Engine.gameFiles(pkg));
        int myUid = android.os.Process.myUid();
        int gameUid = Engine.uidOf(host.act(), pkg);
        String line = "游戏 " + pkg + "\n"
                + "写入模式 " + mode + " · SDK " + android.os.Build.VERSION.SDK_INT + "\n"
                + "uid " + myUid + " · 目标 " + gameUid + (myUid == gameUid ? "（共享）" : "（不同）") + "\n"
                + (gameDir.isDirectory() ? "热更目录就绪" : "热更目录不存在（先运行一次游戏）");
        if (!"直连".equals(mode)) {
            line += "\n提示：不是直连模式。先做一份直装包装上（与游戏同 UID 才能写它的数据目录），"
                    + "或在设置里授予「所有文件访问权限」。";
        }
        info.setText(line);

        listBox.removeAllViews();
        final String patchDir = Paths.patchDir(host.act());
        // 两个来源：① 酸败原版布局——zip 直接放在补丁存放目录根下；② 文件夹补丁 <名>/files/。
        final List<File> zips = Patcher.listPatches(new File(patchDir));
        List<Engine.Patch> patches = host.engine().listPatches();
        if (zips.isEmpty() && patches.isEmpty()) {
            TextView empty = ui.label("还没有补丁。把 zip 放在 " + patchDir + " 下，或点上方「导入补丁包」。");
            empty.setPadding(0, ui.dp(8), 0, ui.dp(8));
            listBox.addView(empty);
            return;
        }

        // ① 根目录 zip（酸败补丁助手的标准布局）——点击安装，长按删除补丁包。
        for (final File zip : zips) {
            LinearLayout row = ui.row("\u2726", zip.getName(),
                    fmtSize(zip.length()) + " · 长按删除",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            installZip(zip);
                        }
                    });
            row.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    confirmDeleteZip(zip);
                    return true;
                }
            });
            listBox.addView(card(row));
        }

        // ② 文件夹补丁（老布局），保留原有的安装/回滚/删除等操作。
        for (final Engine.Patch p : patches) {
            String desc = p.desc;
            if (desc.length() == 0) {
                desc = (p.ver.length() > 0 ? p.ver + " · " : "") + p.count + " 个文件";
            } else {
                desc = desc + (p.ver.length() > 0 ? " · " + p.ver : "") + " · " + p.count + " 个文件";
            }
            LinearLayout row = ui.row("\u2726", p.name, desc, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    menu(p);
                }
            });
            listBox.addView(card(row));
        }
    }

    /** 统一的行卡片外框。 */
    private LinearLayout card(LinearLayout row) {
        LinearLayout wrap = new LinearLayout(host.act());
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setBackground(ui.round(Ui.CARD, 12));
        wrap.setPadding(ui.dp(6), ui.dp(2), ui.dp(6), ui.dp(2));
        wrap.addView(row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = ui.dp(8);
        return wrap;
    }

    /** 走统一安装入口（内部判断 zip，带进度框，含 CAB 定位）。装前先做重复替换检测。 */
    private void installZip(final File zip) {
        final Set<String> files = baseSet(ZipPatch.previewNames(zip));
        final String conflict = conflictWithOthers(zip.getName(), files);
        if (conflict.length() > 0) {
            new AlertDialog.Builder(host.act())
                    .setTitle("重复替换提醒")
                    .setMessage("「" + zip.getName() + "」与已装的其它补丁改动了相同文件：\n"
                            + conflict + "\n\n继续安装只会装这一个，但被重复的文件会被它覆盖。是否继续？")
                    .setPositiveButton("仍然安装这一个", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int which) {
                            doInstallZip(zip);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        } else {
            doInstallZip(zip);
        }
    }

    /** 真正执行单个 zip 安装。 */
    private void doInstallZip(final File zip) {
        InstallFlow.handle(host, zip, zip.getName(), zip.getName(), new InstallFlow.Done() {
            @Override
            public void onDone(boolean ok, String message) {
                if (ok) {
                    refresh();
                }
            }
        });
    }
    /** 长按删除补丁包：只删 zip 源文件，不动已装进游戏的文件。 */
    private void confirmDeleteZip(final File zip) {
        new AlertDialog.Builder(host.act())
                .setTitle("删除补丁包")
                .setMessage("删除补丁文件「" + zip.getName() + "」（" + fmtSize(zip.length()) + "）？\n"
                        + "只删除这个补丁包文件；已经装进游戏的文件不会被回滚，如需还原请到「安装历史 / 回滚」。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        boolean ok = zip.delete();
                        host.log("删除补丁包 " + zip.getName() + (ok ? " 成功" : " 失败"));
                        host.toast(ok ? "已删除「" + zip.getName() + "」" : "删除失败，请检查文件权限");
                        refresh();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 检测 withName/files 与其它所有补丁是否共享文件名；返回给用户的提醒文本，空串表示无冲突。 */
    private String conflictWithOthers(String withName, Set<String> files) {
        StringBuilder sb = new StringBuilder();
        // ① 根目录 zip
        for (File zip : Patcher.listPatches(new File(Paths.patchDir(host.act())))) {
            if (zip.getName().equals(withName)) {
                continue;
            }
            Set<String> inter = new HashSet<String>(files);
            inter.retainAll(baseSet(ZipPatch.previewNames(zip)));
            if (!inter.isEmpty() && sb.length() < 800) {
                sb.append("\n• 与「").append(zip.getName()).append("」重复 ")
                        .append(inter.size()).append(" 个文件（").append(firstFew(inter, 4)).append("）");
            }
        }
        // ② 文件夹补丁
        for (Engine.Patch p : host.engine().listPatches()) {
            if (p.name.equals(withName)) {
                continue;
            }
            Set<String> pnames = new HashSet<String>();
            for (String rel : p.rels) {
                String n = rel.substring(rel.lastIndexOf('/') + 1);
                pnames.add(n.toLowerCase(Locale.ROOT));
            }
            Set<String> inter = new HashSet<String>(files);
            inter.retainAll(baseSet(pnames));
            if (!inter.isEmpty() && sb.length() < 800) {
                sb.append("\n• 与「").append(p.name).append("」重复 ")
                        .append(inter.size()).append(" 个文件（").append(firstFew(inter, 4)).append("）");
            }
        }
        return sb.toString();
    }

    // ---------------- 一键安装所有补丁（含重复替换提醒） ----------------

    private interface InstallAction {
        void run(Busy.Done done);
    }

    private static final class Candidate {
        final String name;
        final Set<String> files;   // 文件名（小写）集合，用于重复检测
        final InstallAction action; // 安装动作（带完成回调）

        Candidate(String name, Set<String> files, InstallAction action) {
            this.name = name;
            this.files = files;
            this.action = action;
        }
    }

    /** 文件名 → 去扩展名后的名字，用于跨补丁比对（不同扩展名也按同名处理）。 */
    private static String baseName(String fileName) {
        int dot = fileName.lastIndexOf('.');
        return (dot > 0 ? fileName.substring(0, dot) : fileName).toLowerCase(Locale.ROOT);
    }

    private static Set<String> baseSet(Set<String> names) {
        Set<String> out = new HashSet<String>();
        for (String n : names) {
            String b = baseName(n);
            if (b.length() > 0) out.add(b);
        }
        return out;
    }

    /** 一键安装：先预检重复替换，让用户勾选要装的补丁，再串行安装。 */
    private void installAll() {
        final String patchDir = Paths.patchDir(host.act());
        final List<Candidate> cands = new ArrayList<Candidate>();

        // ① 根目录 zip
        final List<File> zips = Patcher.listPatches(new File(patchDir));
        for (final File zip : zips) {
            final Set<String> names = baseSet(ZipPatch.previewNames(zip));
            cands.add(new Candidate(zip.getName(), names, new InstallAction() {
                @Override
                public void run(final Busy.Done done) {
                    InstallFlow.handle(host, zip, zip.getName(), zip.getName(), new InstallFlow.Done() {
                        @Override
                        public void onDone(boolean ok, String message) {
                            done.onDone(ok);
                        }
                    });
                }
            }));
        }

        // ② 文件夹补丁
        final List<Engine.Patch> patches = host.engine().listPatches();
        for (final Engine.Patch p : patches) {
            Set<String> names = new HashSet<String>();
            for (String rel : p.rels) {
                String n = rel.substring(rel.lastIndexOf('/') + 1);
                names.add(n.toLowerCase(Locale.ROOT));
            }
            final Set<String> fset = baseSet(names);
            cands.add(new Candidate(p.name, fset, new InstallAction() {
                @Override
                public void run(final Busy.Done done) {
                    final String pkg = host.gamePkg();
                    Busy.run(host, "安装 " + p.name, new Busy.Task() {
                        @Override
                        public String run(Engine.Progress cb) throws Exception {
                            return host.engine().install(host.engine().itemsOf(p, pkg), p.folder, p.folder, cb);
                        }
                    }, done);
                }
            }));
        }

        if (cands.isEmpty()) {
            host.toast("没有可安装的补丁");
            return;
        }

        // 预检重复：共享文件名的补丁对
        final Map<Integer, Set<String>> conflicts = new HashMap<Integer, Set<String>>();
        StringBuilder conflictMsg = new StringBuilder();
        int conflictGroups = 0;
        for (int i = 0; i < cands.size(); i++) {
            Set<String> shared = new HashSet<String>();
            for (int j = i + 1; j < cands.size(); j++) {
                Set<String> inter = new HashSet<String>(cands.get(i).files);
                inter.retainAll(cands.get(j).files);
                if (!inter.isEmpty()) {
                    shared.addAll(inter);
                    if (conflictMsg.length() < 1600) {
                        conflictMsg.append("\n• 「").append(cands.get(i).name)
                                .append("」与「").append(cands.get(j).name)
                                .append("」重复 ").append(inter.size()).append(" 个文件")
                                .append("（").append(firstFew(inter, 4)).append("）");
                    }
                }
            }
            if (!shared.isEmpty()) {
                conflicts.put(i, shared);
                conflictGroups++;
            }
        }

        final String[] labels = new String[cands.size()];
        final boolean[] checked = new boolean[cands.size()];
        for (int i = 0; i < cands.size(); i++) {
            labels[i] = cands.get(i).name
                    + (conflicts.containsKey(i) ? "  ⚠重复" + conflicts.get(i).size() + "个" : "");
            // 冲突补丁默认只勾选第一个，其余取消，避免无提示地互相覆盖
            checked[i] = true;
            for (int j = 0; j < i; j++) {
                if (checked[j] && hasCommon(cands.get(j).files, cands.get(i).files)) {
                    checked[i] = false;
                    break;
                }
            }
        }

        final String message = "共 " + cands.size() + " 个补丁。"
                + (conflictGroups > 0
                    ? "\n\n⚠ 发现 " + conflictGroups + " 处重复替换（同一文件被多个补丁改动）："
                      + conflictMsg.toString()
                      + "\n\n默认每组只勾选了一个。请勾选本次要安装的补丁；被取消的不会安装。"
                    : "\n\n没有发现重复替换，勾选要安装的补丁即可。");

        // 自定义勾选视图：setMessage + setMultiChoiceItems 在当前主题下会把勾选列表挤掉，
        // 导致看不到勾选框、点不动、冲突组两个都被装上。改用真实 CheckBox，状态直接可读。
        final CheckBox[] boxes = new CheckBox[cands.size()];
        ScrollView sv = new ScrollView(host.act());
        LinearLayout wrap = new LinearLayout(host.act());
        wrap.setOrientation(LinearLayout.VERTICAL);
        int pad = ui.dp(16);
        wrap.setPadding(pad, ui.dp(8), pad, ui.dp(8));

        TextView tip = new TextView(host.act());
        tip.setText(message);
        tip.setTextSize(14f);
        tip.setPadding(0, 0, 0, ui.dp(10));
        wrap.addView(tip);

        for (int i = 0; i < cands.size(); i++) {
            CheckBox cb = new CheckBox(host.act());
            cb.setText(labels[i]);
            cb.setChecked(checked[i]);
            boxes[i] = cb;
            wrap.addView(cb);
        }
        sv.addView(wrap);

        new AlertDialog.Builder(host.act())
                .setTitle("一键安装所有补丁")
                .setView(sv)
                .setPositiveButton("安装勾选的", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final List<Candidate> selected = new ArrayList<Candidate>();
                        for (int i = 0; i < cands.size(); i++) {
                            if (boxes[i].isChecked()) selected.add(cands.get(i));
                        }
                        if (selected.isEmpty()) {
                            host.toast("没有勾选任何补丁");
                            return;
                        }
                        installSequentially(selected, 0);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static boolean hasCommon(Set<String> a, Set<String> b) {
        Set<String> t = new HashSet<String>(a);
        t.retainAll(b);
        return !t.isEmpty();
    }

    private static String firstFew(Set<String> set, int n) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        for (String s : set) {
            if (i >= n) {
                sb.append("…");
                break;
            }
            if (i > 0) sb.append(", ");
            sb.append(s);
            i++;
        }
        return sb.toString();
    }

    /** 串行安装：一个真正装完（收到完成回调）再装下一个，全部结束刷新列表。 */
    private void installSequentially(final List<Candidate> list, final int index) {
        if (index >= list.size()) {
            host.toast("已处理 " + list.size() + " 个补丁");
            refresh();
            return;
        }
        final Candidate c = list.get(index);
        try {
            c.action.run(new Busy.Done() {
                @Override
                public void onDone(boolean ok) {
                    // 即使某个失败也继续装下一个，不中断整批
                    installSequentially(list, index + 1);
                }
            });
        } catch (Throwable e) {
            host.log("安装「" + c.name + "」异常：" + e + "，继续下一个");
            installSequentially(list, index + 1);
        }
    }

    private static String fmtSize(long bytes) {
        if (bytes < 1024L) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return (bytes / 1024L) + " KB";
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1024.0 / 1024.0);
    }

    private void menu(final Engine.Patch p) {
        String[] items = {"安装", "回滚（还原到安装前）", "删除已安装的文件", "查看文件", "删除这个补丁"};
        new AlertDialog.Builder(host.act())
                .setTitle(p.name)
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            doInstall(p);
                        } else if (which == 1) {
                            doRestore(p);
                        } else if (which == 2) {
                            confirmDeleteInstalled(p);
                        } else if (which == 3) {
                            showFiles(p);
                        } else {
                            confirmDelete(p);
                        }
                    }
                })
                .show();
    }

    /** 删除该补丁装进游戏目录的文件（不走 Shizuku/SU，按备份清单定位）。 */
    private void confirmDeleteInstalled(final Engine.Patch p) {
        new AlertDialog.Builder(host.act())
                .setTitle("删除已安装的文件")
                .setMessage("删除「" + p.name + "」装进游戏目录的文件（按安装备份清单定位），"
                        + "补丁源文件会保留。确定继续？")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        Busy.run(host, "删除已装文件 " + p.name, new Busy.Task() {
                            @Override
                            public String run(Engine.Progress cb) throws Exception {
                                cb.on(50, "按备份清单删除游戏目录文件…");
                                int n = host.engine().deleteInstalled(p.folder);
                                host.log("删除已装文件：" + p.name + "（" + n + " 个）");
                                return "已删除 " + n + " 个已安装文件";
                            }
                        });
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void doInstall(final Engine.Patch p) {
        Set<String> pnames = new HashSet<String>();
        for (String rel : p.rels) {
            String n = rel.substring(rel.lastIndexOf('/') + 1);
            pnames.add(n.toLowerCase(Locale.ROOT));
        }
        final String conflict = conflictWithOthers(p.name, baseSet(pnames));
        if (conflict.length() > 0) {
            new AlertDialog.Builder(host.act())
                    .setTitle("重复替换提醒")
                    .setMessage("「" + p.name + "」与已装的其它补丁改动了相同文件：\n"
                            + conflict + "\n\n继续安装只会装这一个，但被重复的文件会被它覆盖。是否继续？")
                    .setPositiveButton("仍然安装这一个", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int which) {
                            doInstallNow(p);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
        } else {
            doInstallNow(p);
        }
    }

    /** 真正执行文件夹补丁安装。 */
    private void doInstallNow(final Engine.Patch p) {
        final String pkg = host.gamePkg();
        Busy.run(host, "安装 " + p.name, new Busy.Task() {
            @Override
            public String run(Engine.Progress cb) throws Exception {
                return host.engine().install(host.engine().itemsOf(p, pkg), p.folder, p.folder, cb);
            }
        });
    }

    private void doRestore(final Engine.Patch p) {
        final File bak = host.engine().latestBackup(p.folder);
        if (bak == null) {
            host.toast("这个补丁没有备份记录");
            return;
        }
        Busy.run(host, "还原 " + p.name, new Busy.Task() {
            @Override
            public String run(Engine.Progress cb) throws Exception {
                cb.on(50, "还原 " + bak.getName());
                return host.engine().restore(bak);
            }
        });
    }

    private void confirmDelete(final Engine.Patch p) {
        new AlertDialog.Builder(host.act())
                .setTitle("删除补丁")
                .setMessage("只删除补丁目录下的「" + p.folder + "」，已装进游戏的文件不会回滚。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        ZipPatch.deleteTree(p.dir);
                        host.log("删除补丁 " + p.folder);
                        refresh();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 清理所有安装备份快照。 */
    private void confirmClearBackups() {
        long kb = host.engine().backupSize() / 1024;
        new AlertDialog.Builder(host.act())
                .setTitle("清理备份")
                .setMessage("将删除全部安装前的备份快照（约 " + kb + " KB）。\n"
                        + "清理后无法再用「回滚 / 还原到安装前」恢复这些文件。确定继续？")
                .setPositiveButton("清理", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        Busy.run(host, "清理备份", new Busy.Task() {
                            @Override
                            public String run(Engine.Progress cb) throws Exception {
                                cb.on(50, "删除备份快照…");
                                final int n = host.engine().clearBackups();
                                host.log("已清理 " + n + " 份备份");
                                return "已清理 " + n + " 份备份";
                            }
                        });
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 安装历史：点一条用其备份还原。 */
    private void showHistory() {
        // 打开就先自动清一遍：备份目录已被删、还原清单丢失的记录无法再还原，
        // 留着只会让人误以为还能回滚（就是"备份没了历史还在"的情况）。
        final int autoCleaned = host.engine().cleanInvalidHist();
        final java.util.List<Engine.Hist> list = host.engine().history();
        if (list.isEmpty()) {
            host.toast(autoCleaned > 0
                    ? "已清除 " + autoCleaned + " 条无效记录，当前没有可还原的历史"
                    : "还没有安装历史");
            return;
        }
        String[] items = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            Engine.Hist h = list.get(i);
            items[i] = h.time + "  " + h.tag + "  " + h.name;
        }
        new AlertDialog.Builder(host.act())
                .setTitle("安装历史（点一条还原）"
                        + (autoCleaned > 0 ? " · 已自动清理 " + autoCleaned + " 条" : ""))
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        final Engine.Hist h = list.get(which);
                        final File bak = new File(h.bak);
                        if (h.bak.length() == 0 || !bak.isDirectory()) {
                            host.toast("备份目录不存在，已移除该记录");
                            host.engine().removeHist(h.bak);
                            return;
                        }
                        Busy.run(host, "还原 " + h.tag, new Busy.Task() {
                            @Override
                            public String run(Engine.Progress cb) throws Exception {
                                cb.on(50, "从备份还原…");
                                return host.engine().restore(bak);
                            }
                        });
                    }
                })
                .setPositiveButton("清除无效记录", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        final int n = host.engine().cleanInvalidHist();
                        host.toast(n > 0 ? "已清除 " + n + " 条无效记录" : "没有无效记录");
                    }
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void showFiles(Engine.Patch p) {
        ScrollView sc = new ScrollView(host.act());
        LinearLayout b = new LinearLayout(host.act());
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6));
        sc.addView(b);
        for (String rel : p.rels) {
            b.addView(ui.mono(rel));
        }
        new AlertDialog.Builder(host.act())
                .setTitle(p.name + " · " + p.rels.size() + " 个文件")
                .setView(sc)
                .setNegativeButton("关闭", null)
                .show();
    }

    // ---------------- 安装入口 ----------------

    private void pickZip() {
        host.pickFile(new Host.FilePick() {
            @Override
            public void onPicked(File file, String name) {
                InstallFlow.handle(host, file, name, "本地安装", new InstallFlow.Done() {
                    @Override
                    public void onDone(boolean ok, String message) {
                        refresh();
                    }
                });
            }
        });
    }

    private void pickSingle() {
        host.pickFile(new Host.FilePick() {
            @Override
            public void onPicked(File file, String name) {
                InstallFlow.handle(host, file, name, "单文件", new InstallFlow.Done() {
                    @Override
                    public void onDone(boolean ok, String message) {
                        refresh();
                    }
                });
            }
        });
    }

    private void launchGame() {
        try {
            Intent i = host.act().getPackageManager().getLaunchIntentForPackage(host.gamePkg());
            if (i == null) {
                host.toast("没有找到游戏 " + host.gamePkg());
                return;
            }
            host.act().startActivity(i);
            host.log("已启动 " + host.gamePkg());
        } catch (Throwable e) {
            host.toast("启动失败：" + e);
        }
    }
}