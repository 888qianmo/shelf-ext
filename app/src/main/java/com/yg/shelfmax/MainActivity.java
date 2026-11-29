package com.yg.shelfmax;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** 说明页：状态、步骤、排查命令。真正的逻辑在 MainHook 里。 */
public class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        String ver = "";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
        }
        TextView chip = (TextView) findViewById(R.id.versionChip);
        if (chip != null) {
            chip.setText(ver.length() > 0
                    ? getString(R.string.chip_fmt, ver)
                    : getString(R.string.chip_default));
        }

        final Settings st = Settings.load(this);
        SeekBar seek = (SeekBar) findViewById(R.id.alphaSeek);
        final TextView alphaValue = (TextView) findViewById(R.id.alphaValue);

        if (seek != null) {
            seek.setProgress(st.alpha);
            if (alphaValue != null) alphaValue.setText(getString(R.string.alpha_fmt, st.alpha));
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar bar, int p, boolean fromUser) {
                    if (alphaValue != null) alphaValue.setText(getString(R.string.alpha_fmt, p));
                    if (fromUser) {
                        st.alpha = p;
                        st.save(MainActivity.this);
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar bar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar bar) {
                }
            });
        }

        Switch swShelfPage = (Switch) findViewById(R.id.swShelfPage);
        Switch swAllWidgets = (Switch) findViewById(R.id.swAllWidgets);
        if (swShelfPage != null) {
            swShelfPage.setChecked(st.shelfPage);
            swShelfPage.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                    st.shelfPage = checked;
                    st.save(MainActivity.this);
                }
            });
        }
        if (swAllWidgets != null) {
            swAllWidgets.setChecked(st.allWidgets);
            swAllWidgets.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(android.widget.CompoundButton b, boolean checked) {
                    st.allWidgets = checked;
                    st.save(MainActivity.this);
                }
            });
        }

        View restart = findViewById(R.id.btnRestart);
        if (restart != null) {
            // 直接重启，不再二次确认
            restart.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    restartScope();
                }
            });
        }

        View copy = findViewById(R.id.btnCopy);
        if (copy != null) {
            copy.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        ClipboardManager cm = (ClipboardManager)
                                getSystemService(Context.CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText("logcat", getString(R.string.cmd_copy)));
                            Toast.makeText(MainActivity.this, R.string.copied, Toast.LENGTH_SHORT).show();
                            return;
                        }
                    } catch (Throwable ignored) {
                    }
                    Toast.makeText(MainActivity.this, R.string.copied, Toast.LENGTH_SHORT).show();
                }
            });
        }

        View lsposed = findViewById(R.id.btnLsposed);
        if (lsposed != null) {
            lsposed.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        Intent i = getPackageManager().getLaunchIntentForPackage("org.lsposed.manager");
                        if (i == null) {
                            Toast.makeText(MainActivity.this, R.string.no_lsposed, Toast.LENGTH_SHORT).show();
                            return;
                        }
                        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(i);
                    } catch (Throwable t) {
                        Toast.makeText(MainActivity.this, R.string.no_lsposed, Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }

        View about = findViewById(R.id.btnAbout);
        if (about != null) {
            about.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle(R.string.btn_about)
                            .setMessage(R.string.about_text)
                            .setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int w) {
                                    d.dismiss();
                                }
                            })
                            .show();
                }
            });
        }
    }

    /** force-stop 速览和桌面，让 LSPosed 重新注入模块。需要 root（su）。 */
    private void restartScope() {
        Toast.makeText(this, R.string.restart_doing, Toast.LENGTH_SHORT).show();
        final String[] pkgs = {"com.coloros.assistantscreen", "com.android.launcher", "com.coloros.gallery3d"};
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = true;
                ActivityManager am = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
                for (String p : pkgs) {
                    boolean done = false;
                    try {
                        Process pr = Runtime.getRuntime().exec(new String[]{"su", "-c", "am force-stop " + p});
                        done = pr.waitFor() == 0;
                    } catch (Throwable ignored) {
                    }
                    if (!done && am != null) {
                        try {
                            am.killBackgroundProcesses(p);
                            done = true;
                        } catch (Throwable ignored) {
                        }
                    }
                    if (!done) ok = false;
                }
                final boolean success = ok;
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(MainActivity.this,
                                success ? R.string.restart_done : R.string.restart_fail,
                                Toast.LENGTH_SHORT).show();
                    }
                });
            }
        }).start();
    }
}
