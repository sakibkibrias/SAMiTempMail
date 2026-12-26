package com.sami.tempmail;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.animation.*;
import android.webkit.*;
import android.widget.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.text.*;
import java.util.*;
import java.util.regex.*;

public class MainActivity extends Activity {
    static final String API = "https://api.guerrillamail.com/ajax.php";
    static final String SEND_PROXY = "https://sami-temp-mail-server.onrender.com/api/send";
    static final String SENDER = "sakibkibria22@gmail.com";
    static final String UA = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";
    static final int BLUE = 0xFF007AFF, GREY = 0xFF8E8E93, BG = 0xFFF2F2F7, RED = 0xFFFF3B30;

    Typeface font;
    SharedPreferences sp;
    Handler h = new Handler(Looper.getMainLooper());
    String addr = "", sid = "", lastStatus = "";
    LinearLayout root, listBox;
    TextView addrTv, statusTv;
    Button copyBtn, newBtn, customBtn, refreshBtn;
    ProgressBar spin;
    JSONArray history = new JSONArray();   // [{addr,sid,ts,used}]
    JSONArray sentLog = new JSONArray();   // [{to,subj,body,from,ts}]
    List<JSONObject> inbox = new ArrayList<>();  // unified, newest first
    String viewFilter = "";  // "" = all inboxes, "sent", or an address
    TextView inboxTitle;
    View drawerDim; LinearLayout drawerPanel; boolean drawerOpen = false;
    int refreshGen = 0;
    Set<String> knownIds = new HashSet<>();
    boolean refreshing = false, generating = false, firstLoad = true, inDetail = false, inCompose = false, sending = false;
    String pendTo = "", pendSubj = "", pendBody = "";
    Button pendSend; ProgressBar pendSpin; TextView pendErr, pendFrom;

    final Runnable autoRefresh = new Runnable() {
        public void run() {
            if (history.length() > 0 && !inDetail && !inCompose) refresh(false);
            h.postDelayed(this, 10000);
        }
    };

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    GradientDrawable card(int c, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(c);
        g.setCornerRadius(dp(r));
        return g;
    }

    TextView tv(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(font, bold ? Typeface.BOLD : Typeface.NORMAL);
        return t;
    }

    Button btn(String s, boolean primary) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setSingleLine(true);
        b.setTypeface(font, Typeface.BOLD);
        b.setTextSize(15);
        b.setTextColor(primary ? Color.WHITE : BLUE);
        b.setBackground(card(primary ? BLUE : 0xFFE8F1FF, 14));
        b.setPadding(dp(12), dp(10), dp(12), dp(10));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN)
                v.animate().scaleX(.96f).scaleY(.96f).setDuration(90).start();
            if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL)
                v.animate().scaleX(1).scaleY(1).setDuration(160)
                        .setInterpolator(new OvershootInterpolator(2)).start();
            return false;
        });
        return b;
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    void copy(String s) {
        ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                .setPrimaryClip(ClipData.newPlainText("mail", s));
        toast("Copied: " + s);
    }

    void setStatus(String s) {
        lastStatus = s;
        if (statusTv != null) statusTv.setText(s);
    }

    String domain() {
        int i = addr.indexOf('@');
        return i >= 0 ? addr.substring(i + 1) : "guerrillamailblock.com";
    }

    String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    void save() {
        sp.edit().putString("addr", addr).putString("sid", sid).apply();
        recordHistory();
    }

    // Remember every address ever used (max 20), newest used first.
    void recordHistory() {
        if (addr.isEmpty() || sid.isEmpty()) return;
        long now = System.currentTimeMillis();
        JSONArray out = new JSONArray();
        JSONObject cur = null;
        for (int i = 0; i < history.length(); i++) {
            JSONObject e = history.optJSONObject(i);
            if (e == null) continue;
            if (e.optString("addr").equals(addr)) { cur = e; continue; }
            // Same session renamed (custom address): old name no longer exists.
            if (e.optString("sid").equals(sid)) continue;
            out.put(e);
        }
        if (cur == null) {
            cur = new JSONObject();
            try { cur.put("ts", now); } catch (Exception ignored) {}
        }
        try {
            cur.put("addr", addr); cur.put("sid", sid); cur.put("used", now);
        } catch (Exception ignored) {}
        JSONArray fin = new JSONArray();
        fin.put(cur);
        for (int i = 0; i < out.length() && fin.length() < 20; i++) fin.put(out.opt(i));
        history = fin;
        sp.edit().putString("history", history.toString()).apply();
    }

    void saveSentLog() { sp.edit().putString("sent", sentLog.toString()).apply(); }

    String ago(long ts) {
        long m = (System.currentTimeMillis() - ts) / 60000;
        if (m < 1) return "just now";
        if (m < 60) return m + " min ago";
        long hr = m / 60;
        return hr + (hr == 1 ? " hour ago" : " hours ago");
    }

    void setBusy(boolean busy) {
        if (newBtn != null) newBtn.setEnabled(!busy);
        if (customBtn != null) customBtn.setEnabled(!busy);
        if (copyBtn != null) copyBtn.setEnabled(!busy && !addr.isEmpty());
        float a = busy ? 0.45f : 1f;
        if (newBtn != null) newBtn.setAlpha(a);
        if (customBtn != null) customBtn.setAlpha(a);
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        try { font = Typeface.createFromAsset(getAssets(), "Inter-Variable.ttf"); }
        catch (Exception e) { font = Typeface.DEFAULT; }
        sp = getSharedPreferences("tm", MODE_PRIVATE);
        addr = sp.getString("addr", "");
        sid = sp.getString("sid", "");
        try { history = new JSONArray(sp.getString("history", "[]")); } catch (Exception e) { history = new JSONArray(); }
        try { sentLog = new JSONArray(sp.getString("sent", "[]")); } catch (Exception e) { sentLog = new JSONArray(); }
        recordHistory();  // migrate the pre-1.2.0 single address into history
        showHome();
        if (addr.isEmpty() || sid.isEmpty()) generate(false);
        else refresh(false);
        h.postDelayed(autoRefresh, 10000);
    }

    @Override protected void onDestroy() {
        h.removeCallbacks(autoRefresh);
        super.onDestroy();
    }

    void showHome() {
        inDetail = false;
        inCompose = false;
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(28), dp(20), dp(28));
        sv.addView(root);
        FrameLayout frame = new FrameLayout(this);
        frame.addView(sv);
        Button fab = btn("\u270E", true);
        fab.setTextSize(24);
        fab.setBackground(card(BLUE, 30));
        fab.setElevation(dp(6));
        fab.setContentDescription("Compose email");
        fab.setOnClickListener(v -> showCompose("", ""));
        FrameLayout.LayoutParams fl = new FrameLayout.LayoutParams(dp(60), dp(60));
        fl.gravity = Gravity.BOTTOM | Gravity.END;
        fl.setMargins(0, 0, dp(20), dp(24));
        frame.addView(fab, fl);
        buildDrawer(frame);
        setContentView(frame);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout burger = new LinearLayout(this);
        burger.setOrientation(LinearLayout.VERTICAL);
        burger.setGravity(Gravity.CENTER);
        burger.setBackground(card(Color.WHITE, 14));
        burger.setElevation(dp(2));
        burger.setContentDescription("Menu: all inboxes and my addresses");
        for (int i = 0; i < 3; i++) {
            View bar = new View(this);
            bar.setBackground(card(Color.BLACK, 2));
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(20), dp(3));
            if (i > 0) bl.topMargin = dp(5);
            burger.addView(bar, bl);
        }
        burger.setOnClickListener(v -> openDrawer());
        LinearLayout.LayoutParams bgl = new LinearLayout.LayoutParams(dp(48), dp(48));
        bgl.rightMargin = dp(14);
        head.addView(burger, bgl);
        head.addView(tv("SAMi Temp Mail", 28, Color.BLACK, true));
        root.addView(head);
        TextView sub = tv("Auto-generated disposable email. Use it to sign up on sites, "
                + "verification mail arrives here. Address lasts about 1 hour. "
                + "Tap the menu for all your addresses and the unified inbox.", 13, GREY, false);
        sub.setPadding(0, dp(6), 0, dp(18));
        root.addView(sub);

        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(card(Color.WHITE, 20));
        c.setPadding(dp(18), dp(18), dp(18), dp(18));
        c.setElevation(dp(2));
        c.addView(tv("YOUR EMAIL ADDRESS", 11, GREY, true));
        addrTv = tv(addr.isEmpty() ? "Generating..." : addr, 17, Color.BLACK, true);
        addrTv.setPadding(0, dp(8), 0, dp(14));
        addrTv.setTextIsSelectable(true);
        addrTv.setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE);
        c.addView(addrTv);

        // Row 1: Copy + New Address, equal width, never squeezed.
        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        copyBtn = btn("Copy", true);
        copyBtn.setOnClickListener(v -> {
            if (addr.isEmpty()) toast("Address is still generating");
            else copy(addr);
        });
        newBtn = btn("New Address", false);
        newBtn.setOnClickListener(v -> generate(true));
        row1.addView(copyBtn, new LinearLayout.LayoutParams(0, dp(48), 1));
        Space s1 = new Space(this);
        row1.addView(s1, new LinearLayout.LayoutParams(dp(10), 1));
        row1.addView(newBtn, new LinearLayout.LayoutParams(0, dp(48), 1));
        c.addView(row1);

        // Row 2: Custom Address, full width.
        customBtn = btn("Custom Address", false);
        customBtn.setOnClickListener(v -> customDialog());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, dp(48));
        clp.topMargin = dp(10);
        c.addView(customBtn, clp);
        Button composeBtn = btn("Compose Email", true);
        composeBtn.setOnClickListener(v -> showCompose("", ""));
        LinearLayout.LayoutParams cpl = new LinearLayout.LayoutParams(-1, dp(48));
        cpl.topMargin = dp(10);
        c.addView(composeBtn, cpl);
        root.addView(c);

        LinearLayout hr = new LinearLayout(this);
        hr.setOrientation(LinearLayout.HORIZONTAL);
        hr.setGravity(Gravity.CENTER_VERTICAL);
        hr.setPadding(0, dp(24), 0, dp(6));
        inboxTitle = tv("All Inboxes", 22, Color.BLACK, true);
        inboxTitle.setSingleLine(true);
        inboxTitle.setEllipsize(TextUtils.TruncateAt.END);
        hr.addView(inboxTitle, new LinearLayout.LayoutParams(0, -2, 1));
        spin = new ProgressBar(this);
        spin.setVisibility(View.GONE);
        LinearLayout.LayoutParams spl = new LinearLayout.LayoutParams(dp(22), dp(22));
        spl.rightMargin = dp(10);
        hr.addView(spin, spl);
        refreshBtn = btn("Refresh", false);
        refreshBtn.setOnClickListener(v -> refresh(true));
        hr.addView(refreshBtn, new LinearLayout.LayoutParams(-2, dp(44)));
        root.addView(hr);

        statusTv = tv(lastStatus, 12, GREY, false);
        root.addView(statusTv);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(0, dp(8), 0, 0);
        root.addView(listBox);
        renderList();
        setBusy(generating);
        root.setPadding(dp(20), dp(28), dp(20), dp(110));

        root.setAlpha(0);
        root.setTranslationY(dp(16));
        root.animate().alpha(1).translationY(0).setDuration(350).start();
    }

    void customDialog() {
        if (sid.isEmpty()) { toast("Wait for your address to generate first"); return; }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(22), dp(8), dp(22), dp(4));
        box.addView(tv("Type your name", 13, GREY, false));
        EditText et = new EditText(this);
        et.setHint("e.g. sami2026");
        et.setSingleLine(true);
        et.setTypeface(font);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        box.addView(et);
        TextView preview = tv("Your address: yourname@" + domain(), 14, BLUE, true);
        preview.setPadding(0, dp(10), 0, 0);
        box.addView(preview);
        TextView err = tv("", 13, RED, false);
        err.setPadding(0, dp(8), 0, 0);
        err.setVisibility(View.GONE);
        box.addView(err);
        et.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {
                String u = s.toString().trim();
                preview.setText("Your address: " + (u.isEmpty() ? "yourname" : u) + "@" + domain());
                err.setVisibility(View.GONE);
            }
            public void afterTextChanged(Editable s) {}
        });

        AlertDialog d = new AlertDialog.Builder(this)
                .setTitle("Custom Address")
                .setMessage("Choose your own name for this email address.")
                .setView(box)
                .setPositiveButton("Set Address", null)
                .setNegativeButton("Cancel", null)
                .create();
        d.show();
        Button set = d.getButton(AlertDialog.BUTTON_POSITIVE);
        set.setOnClickListener(v -> {
            String u = et.getText().toString().trim();
            if (!u.matches("[A-Za-z0-9][A-Za-z0-9._-]{2,29}")) {
                err.setText("Use at least 3 letters or numbers. Dot, underscore and hyphen are allowed.");
                err.setVisibility(View.VISIBLE);
                return;
            }
            set.setEnabled(false);
            set.setText("Setting...");
            err.setVisibility(View.GONE);
            apiJson("f=set_email_user&email_user=" + enc(u) + "&sid_token=" + enc(sid),
                o -> {
                    String newAddr = o.optString("email_addr", "");
                    String aliasErr = o.optString("alias_error", "");
                    if (newAddr.isEmpty() || !aliasErr.isEmpty()) {
                        set.setEnabled(true);
                        set.setText("Set Address");
                        err.setText(aliasErr.isEmpty()
                                ? "That name could not be set. Try another name."
                                : "That name is not available. Try another name.");
                        err.setVisibility(View.VISIBLE);
                        return;
                    }
                    addr = newAddr;
                    String ns = o.optString("sid_token", "");
                    if (!ns.isEmpty()) sid = ns;
                    save();
                    d.dismiss();
                    if (addrTv != null) addrTv.setText(addr);
                    setBusy(false);
                    toast("Address set: " + addr);
                    setStatus("Custom address ready");
                    refresh(false);
                },
                msg -> {
                    set.setEnabled(true);
                    set.setText("Set Address");
                    err.setText(msg);
                    err.setVisibility(View.VISIBLE);
                });
        });
    }

    void generate(boolean fresh) {
        if (generating) return;
        generating = true;
        setBusy(true);
        String oldAddr = addr;
        if (addrTv != null) addrTv.setText("Generating...");
        setStatus("Generating address...");
        Runnable getNew = () -> apiJson("f=get_email_address",
            o -> {
                String na = o.optString("email_addr", "");
                String ns = o.optString("sid_token", "");
                generating = false;
                if (na.isEmpty() || ns.isEmpty()) {
                    addr = oldAddr;
                    if (addrTv != null) addrTv.setText(addr.isEmpty() ? "Tap New Address" : addr);
                    setBusy(false);
                    setStatus("Could not create an address. Tap New Address to retry.");
                    toast("Could not create address, try again");
                    return;
                }
                addr = na;
                sid = ns;
                save();  // recorded in history; old addresses stay alive
                viewFilter = "";
                if (addrTv != null) addrTv.setText(addr);
                setBusy(false);
                renderList();
                setStatus("New address ready");
                toast("New address: " + addr);
                refresh(false);
            },
            msg -> {
                generating = false;
                addr = oldAddr;
                if (addrTv != null) addrTv.setText(addr.isEmpty() ? "Tap New Address" : addr);
                setBusy(false);
                setStatus(msg + " Tap New Address to retry.");
                toast(msg);
            });
        // NOTE: no forget_me here. The old address must stay alive on the
        // server so it can be recovered and its inbox keeps receiving mail
        // in the unified inbox (addresses live about 1 hour).
        getNew.run();
    }

    void refresh(boolean manual) {
        if (history.length() == 0) {
            if (manual) generate(false);
            return;
        }
        if (refreshing) {
            if (manual) toast("Already checking inbox...");
            return;
        }
        refreshing = true;
        final int gen = ++refreshGen;
        if (spin != null) spin.setVisibility(View.VISIBLE);
        if (refreshBtn != null) { refreshBtn.setEnabled(false); refreshBtn.setText("Checking..."); }
        setStatus("Checking all inboxes...");
        final List<JSONObject> entries = new ArrayList<>();
        for (int i = 0; i < history.length(); i++) {
            JSONObject e = history.optJSONObject(i);
            if (e != null && !e.optString("sid").isEmpty()) entries.add(e);
        }
        final List<JSONObject> merged = new ArrayList<>();
        final int[] pending = {entries.size()};
        final int[] failures = {0};
        final String[] firstErr = {""};
        Runnable finish = () -> {
            if (gen != refreshGen) return;
            refreshing = false;
            if (spin != null) spin.setVisibility(View.GONE);
            if (refreshBtn != null) { refreshBtn.setEnabled(true); refreshBtn.setText("Refresh"); }
            // Add locally recorded sent mails, then sort newest first.
            for (int i = 0; i < sentLog.length(); i++) {
                JSONObject se = sentLog.optJSONObject(i);
                if (se == null) continue;
                JSONObject m = new JSONObject();
                try {
                    m.put("_sent", true);
                    m.put("_addr", se.optString("from"));
                    m.put("mail_id", "sent" + se.optLong("ts"));
                    m.put("mail_from", "To: " + se.optString("to"));
                    m.put("mail_subject", se.optString("subj", "(no subject)"));
                    m.put("mail_excerpt", se.optString("body"));
                    m.put("mail_timestamp", se.optLong("ts") / 1000);
                    m.put("mail_read", 1);
                } catch (Exception ignored) {}
                merged.add(m);
            }
            Collections.sort(merged, (a, b) ->
                    Long.compare(b.optLong("mail_timestamp"), a.optLong("mail_timestamp")));
            // Dedupe by address + mail_id.
            List<JSONObject> ded = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (JSONObject m : merged) {
                String k = m.optString("_addr") + "|" + m.optString("mail_id");
                if (seen.add(k)) ded.add(m);
            }
            inbox = ded;
            int newCount = 0, received = 0;
            for (JSONObject m : inbox) {
                if (m.optBoolean("_sent")) continue;
                received++;
                String k = m.optString("_addr") + "|" + m.optString("mail_id");
                if (knownIds.add(k)) newCount++;
            }
            String time = new SimpleDateFormat("h:mm:ss a", Locale.US).format(new Date());
            if (failures[0] == entries.size() && !entries.isEmpty()) {
                setStatus(firstErr[0] + " Tap Refresh to retry.");
                if (manual) toast(firstErr[0]);
            } else if (received == 0) {
                setStatus("No mail yet. Checked " + entries.size() + " address(es). Updated "
                        + time + ". Auto-checks every 10 seconds.");
            } else {
                setStatus(received + " mail(s) across " + entries.size()
                        + " address(es). Updated " + time + ".");
            }
            renderList();
            if (!firstLoad && newCount > 0)
                toast(newCount + " new mail" + (newCount > 1 ? "s" : "") + " arrived");
            else if (manual && newCount == 0 && failures[0] < entries.size())
                toast("Inbox up to date");
            firstLoad = false;
        };
        if (entries.isEmpty()) { finish.run(); return; }
        for (JSONObject e : entries) {
            final String eAddr = e.optString("addr");
            final String eSid = e.optString("sid");
            apiJson("f=check_email&seq=0&sid_token=" + enc(eSid),
                o -> {
                    JSONArray l = o.optJSONArray("list");
                    if (l != null) for (int i = 0; i < l.length(); i++) {
                        JSONObject m = l.optJSONObject(i);
                        if (m == null) continue;
                        try { m.put("_addr", eAddr); m.put("_sid", eSid); }
                        catch (Exception ignored) {}
                        merged.add(m);
                    }
                    if (--pending[0] == 0) finish.run();
                },
                msg -> {
                    failures[0]++;
                    if (firstErr[0].isEmpty()) firstErr[0] = msg;
                    if (--pending[0] == 0) finish.run();
                });
        }
    }

    void renderList() {
        if (listBox == null) return;
        if (inboxTitle != null)
            inboxTitle.setText(viewFilter.isEmpty() ? "All Inboxes"
                    : viewFilter.equals("sent") ? "Sent" : viewFilter);
        listBox.removeAllViews();
        List<JSONObject> show = new ArrayList<>();
        for (JSONObject m : inbox) {
            if (viewFilter.isEmpty()) show.add(m);
            else if (viewFilter.equals("sent")) { if (m.optBoolean("_sent")) show.add(m); }
            else if (!m.optBoolean("_sent") && viewFilter.equals(m.optString("_addr"))) show.add(m);
        }
        if (show.isEmpty()) {
            LinearLayout e = new LinearLayout(this);
            e.setOrientation(LinearLayout.VERTICAL);
            e.setGravity(Gravity.CENTER);
            e.setBackground(card(Color.WHITE, 20));
            e.setPadding(dp(20), dp(36), dp(20), dp(36));
            e.addView(tv(viewFilter.equals("sent") ? "No sent mail yet" : "No mail yet",
                    17, Color.BLACK, true));
            TextView t = tv(viewFilter.equals("sent")
                    ? "Mail you send from a temp address\nwill be listed here."
                    : "Copy your address, sign up on a site,\nverification mail will appear here.\nMail to any of your addresses shows in All Inboxes.",
                    13, GREY, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(8), 0, 0);
            e.addView(t);
            listBox.addView(e);
            return;
        }
        for (int i = 0; i < show.size(); i++) {
            JSONObject m = show.get(i);
            boolean sent = m.optBoolean("_sent");
            boolean unread = !sent && m.optInt("mail_read", 0) == 0;
            LinearLayout c = new LinearLayout(this);
            c.setOrientation(LinearLayout.VERTICAL);
            c.setBackground(card(Color.WHITE, 16));
            c.setPadding(dp(16), dp(14), dp(16), dp(14));
            c.setElevation(dp(1));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(10);
            c.setLayoutParams(lp);
            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            if (unread) {
                View dot = new View(this);
                dot.setBackground(card(BLUE, 5));
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(9), dp(9));
                dl.setMargins(0, dp(6), dp(8), 0);
                top.addView(dot, dl);
            }
            TextView from = tv(m.optString("mail_from"), 14, Color.BLACK, unread);
            from.setSingleLine(true);
            from.setEllipsize(TextUtils.TruncateAt.END);
            top.addView(from, new LinearLayout.LayoutParams(0, -2, 1));
            long ts = m.optLong("mail_timestamp") * 1000;
            top.addView(tv(ts > 0
                    ? new SimpleDateFormat("h:mm a", Locale.US).format(new Date(ts)) : "",
                    12, GREY, false));
            c.addView(top);
            TextView subj = tv(m.optString("mail_subject", "(no subject)"), 15, Color.BLACK, unread);
            subj.setPadding(0, dp(4), 0, 0);
            c.addView(subj);
            String ex = m.optString("mail_excerpt");
            if (!ex.isEmpty()) {
                TextView e2 = tv(ex, 13, GREY, false);
                e2.setMaxLines(2);
                e2.setEllipsize(TextUtils.TruncateAt.END);
                e2.setPadding(0, dp(3), 0, 0);
                c.addView(e2);
            }
            // Which temp address this mail belongs to.
            TextView chip = tv((sent ? "from: " : "to: ") + m.optString("_addr"),
                    11, sent ? 0xFF34C759 : BLUE, true);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setBackground(card(sent ? 0xFFE6F7EC : 0xFFE8F1FF, 10));
            chip.setPadding(dp(10), dp(5), dp(10), dp(5));
            LinearLayout.LayoutParams chl = new LinearLayout.LayoutParams(-2, -2);
            chl.topMargin = dp(9);
            c.addView(chip, chl);
            c.setOnClickListener(v -> openMail(m));
            c.setAlpha(0);
            c.setTranslationY(dp(12));
            c.animate().alpha(1).translationY(0).setDuration(300)
                    .setStartDelay(Math.min(i, 8) * 50L).start();
            listBox.addView(c);
        }
    }

    void openMail(JSONObject mail) {
        if (mail.optBoolean("_sent")) { openSent(mail); return; }
        String id = mail.optString("mail_id");
        String mSid = mail.optString("_sid", sid);
        String mAddr = mail.optString("_addr", addr);
        setStatus("Opening mail...");
        toast("Opening mail...");
        apiJson("f=fetch_email&email_id=" + enc(id) + "&sid_token=" + enc(mSid),
            o -> {
                inDetail = true;
                String body = o.optString("mail_body", "");
                ScrollView sv = new ScrollView(this);
                sv.setBackgroundColor(Color.WHITE);
                LinearLayout r = new LinearLayout(this);
                r.setOrientation(LinearLayout.VERTICAL);
                r.setPadding(dp(20), dp(24), dp(20), dp(24));
                sv.addView(r);
                Button back = btn("< Inbox", false);
                back.setOnClickListener(v -> { showHome(); refresh(false); });
                LinearLayout br = new LinearLayout(this);
                br.addView(back, new LinearLayout.LayoutParams(-2, dp(44)));
                r.addView(br);
                TextView subj = tv(o.optString("mail_subject", "(no subject)"), 22, Color.BLACK, true);
                subj.setPadding(0, dp(16), 0, dp(6));
                r.addView(subj);
                r.addView(tv("From: " + o.optString("mail_from"), 13, GREY, false));
                TextView toLine = tv("To: " + mAddr + "  (your temp address)", 13, BLUE, true);
                toLine.setPadding(0, dp(4), 0, 0);
                r.addView(toLine);
                Button reply = btn("Reply", true);
                String rTo = o.optString("mail_from");
                String rSubj = o.optString("mail_subject", "");
                reply.setOnClickListener(v -> showCompose(rTo,
                        rSubj.toLowerCase().startsWith("re:") ? rSubj : "Re: " + rSubj));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, dp(48));
                rlp.topMargin = dp(14);
                r.addView(reply, rlp);
                String text = stripHtml(body);
                Matcher cm = Pattern.compile("(?<!\\d)(\\d{4,8})(?!\\d)").matcher(text);
                if (cm.find()) {
                    String code = cm.group(1);
                    LinearLayout chip = new LinearLayout(this);
                    chip.setOrientation(LinearLayout.HORIZONTAL);
                    chip.setGravity(Gravity.CENTER_VERTICAL);
                    chip.setBackground(card(0xFFE8F1FF, 16));
                    chip.setPadding(dp(16), dp(14), dp(16), dp(14));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.setMargins(0, dp(16), 0, 0);
                    chip.setLayoutParams(lp);
                    chip.addView(tv("Code: " + code, 22, BLUE, true),
                            new LinearLayout.LayoutParams(0, -2, 1));
                    Button cb = btn("Copy", true);
                    cb.setOnClickListener(v -> copy(code));
                    chip.addView(cb, new LinearLayout.LayoutParams(-2, dp(44)));
                    r.addView(chip);
                }
                WebView wv = new WebView(this);
                wv.getSettings().setJavaScriptEnabled(false);
                wv.setWebViewClient(new WebViewClient() {
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest q) {
                        try { startActivity(new Intent(Intent.ACTION_VIEW, q.getUrl())); }
                        catch (Exception e) {}
                        return true;
                    }
                });
                LinearLayout.LayoutParams wl = new LinearLayout.LayoutParams(-1, dp(520));
                wl.setMargins(0, dp(16), 0, 0);
                wv.setLayoutParams(wl);
                wv.loadDataWithBaseURL(null,
                        "<meta name=viewport content='width=device-width,initial-scale=1'>"
                        + "<style>body{font-family:sans-serif;font-size:15px;color:#111;"
                        + "line-height:1.5;word-wrap:break-word}img{max-width:100%}</style>" + body,
                        "text/html", "utf-8", null);
                r.addView(wv);
                setContentView(sv);
                r.setAlpha(0);
                r.animate().alpha(1).setDuration(300).start();
            },
            msg -> {
                setStatus(msg + " Tap the mail to retry.");
                toast(msg);
            });
    }


    // ---------- Drawer: All Inboxes / Sent / My Addresses ----------
    void buildDrawer(FrameLayout frame) {
        drawerDim = new View(this);
        drawerDim.setBackgroundColor(0x66000000);
        drawerDim.setVisibility(View.GONE);
        drawerDim.setAlpha(0);
        drawerDim.setOnClickListener(v -> closeDrawer());
        frame.addView(drawerDim, new FrameLayout.LayoutParams(-1, -1));

        drawerPanel = new LinearLayout(this);
        drawerPanel.setOrientation(LinearLayout.VERTICAL);
        drawerPanel.setBackgroundColor(Color.WHITE);
        drawerPanel.setElevation(dp(16));
        int w = Math.min(dp(320), (int) (getResources().getDisplayMetrics().widthPixels * 0.86));
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(w, -1);
        pl.gravity = Gravity.START;
        drawerPanel.setLayoutParams(pl);
        drawerPanel.setTranslationX(-w);
        drawerPanel.setVisibility(View.GONE);
        // Drag left on empty drawer space to close.
        final float[] downX = {0};
        drawerPanel.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) downX[0] = e.getRawX();
            if (e.getAction() == MotionEvent.ACTION_UP
                    && downX[0] - e.getRawX() > dp(60)) closeDrawer();
            return false;
        });
        frame.addView(drawerPanel);
        drawerOpen = false;
    }

    void openDrawer() {
        if (drawerPanel == null) return;
        fillDrawer();
        drawerDim.setVisibility(View.VISIBLE);
        drawerDim.animate().alpha(1).setDuration(220).start();
        drawerPanel.setVisibility(View.VISIBLE);
        drawerPanel.animate().translationX(0).setDuration(300)
                .setInterpolator(new DecelerateInterpolator()).start();
        drawerOpen = true;
    }

    void closeDrawer() {
        if (drawerPanel == null || !drawerOpen) return;
        drawerOpen = false;
        drawerDim.animate().alpha(0).setDuration(200)
                .withEndAction(() -> drawerDim.setVisibility(View.GONE)).start();
        drawerPanel.animate().translationX(-drawerPanel.getWidth()).setDuration(260)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> drawerPanel.setVisibility(View.GONE)).start();
    }

    LinearLayout drawerRow(String title, String sub, boolean selected) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setBackground(card(selected ? 0xFFE8F1FF : Color.WHITE, 14));
        r.setPadding(dp(14), dp(12), dp(14), dp(12));
        r.addView(tv(title, 16, selected ? BLUE : Color.BLACK, true));
        if (sub != null && !sub.isEmpty()) {
            TextView st = tv(sub, 12, GREY, false);
            st.setPadding(0, dp(3), 0, 0);
            r.addView(st);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        r.setLayoutParams(lp);
        return r;
    }

    void fillDrawer() {
        drawerPanel.removeAllViews();
        ScrollView sv = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(18), dp(30), dp(18), dp(30));
        sv.addView(col);
        drawerPanel.addView(sv, new LinearLayout.LayoutParams(-1, -1));

        col.addView(tv("SAMi Temp Mail", 22, Color.BLACK, true));
        TextView hint = tv("Every address you have used is kept here. "
                + "Mail to any of them arrives in All Inboxes. "
                + "Addresses live about 1 hour on the server, so recover "
                + "works while an address is still alive.", 12, GREY, false);
        hint.setPadding(0, dp(6), 0, dp(18));
        col.addView(hint);

        int received = 0;
        for (JSONObject m : inbox) if (!m.optBoolean("_sent")) received++;
        LinearLayout all = drawerRow("All Inboxes",
                received + " mail(s) - " + history.length() + " address(es)",
                viewFilter.isEmpty());
        all.setOnClickListener(v -> { viewFilter = ""; closeDrawer(); renderList(); refresh(false); });
        col.addView(all);
        LinearLayout sent = drawerRow("Sent",
                sentLog.length() + " sent mail(s)", viewFilter.equals("sent"));
        sent.setOnClickListener(v -> { viewFilter = "sent"; closeDrawer(); renderList(); });
        col.addView(sent);

        TextView sec = tv("MY ADDRESSES", 11, GREY, true);
        sec.setPadding(dp(4), dp(16), 0, dp(10));
        col.addView(sec);

        if (history.length() == 0)
            col.addView(tv("No addresses yet.", 13, GREY, false));

        for (int i = 0; i < history.length(); i++) {
            JSONObject e = history.optJSONObject(i);
            if (e == null) continue;
            String eAddr = e.optString("addr");
            String eSid = e.optString("sid");
            boolean active = eAddr.equals(addr);
            LinearLayout cardBox = new LinearLayout(this);
            cardBox.setOrientation(LinearLayout.VERTICAL);
            cardBox.setBackground(card(active ? 0xFFE8F1FF : BG, 16));
            cardBox.setPadding(dp(14), dp(12), dp(14), dp(12));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, -2);
            cl.bottomMargin = dp(10);
            cardBox.setLayoutParams(cl);

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView at = tv(eAddr, 14, Color.BLACK, true);
            at.setSingleLine(true);
            at.setEllipsize(TextUtils.TruncateAt.END);
            top.addView(at, new LinearLayout.LayoutParams(0, -2, 1));
            if (active) {
                TextView badge = tv("ACTIVE", 10, Color.WHITE, true);
                badge.setBackground(card(BLUE, 8));
                badge.setPadding(dp(8), dp(3), dp(8), dp(3));
                top.addView(badge);
            }
            cardBox.addView(top);
            int cnt = 0;
            for (JSONObject m : inbox)
                if (!m.optBoolean("_sent") && eAddr.equals(m.optString("_addr"))) cnt++;
            TextView meta = tv("Used " + ago(e.optLong("used", e.optLong("ts")))
                    + "  -  " + cnt + " mail(s) in inbox", 12, GREY, false);
            meta.setPadding(0, dp(4), 0, dp(10));
            cardBox.addView(meta);

            LinearLayout btns = new LinearLayout(this);
            btns.setOrientation(LinearLayout.HORIZONTAL);
            Button use = btn(active ? "In Use" : "Recover / Use", !active);
            use.setEnabled(!active);
            use.setOnClickListener(v -> recoverAddress(eAddr, eSid));
            btns.addView(use, new LinearLayout.LayoutParams(0, dp(42), 1));
            Space sp2 = new Space(this);
            btns.addView(sp2, new LinearLayout.LayoutParams(dp(8), 1));
            Button del = btn("Delete", false);
            del.setTextColor(RED);
            del.setOnClickListener(v -> {
                JSONArray out = new JSONArray();
                for (int j = 0; j < history.length(); j++) {
                    JSONObject x = history.optJSONObject(j);
                    if (x != null && !x.optString("addr").equals(eAddr)) out.put(x);
                }
                history = out;
                sp.edit().putString("history", history.toString()).apply();
                if (viewFilter.equals(eAddr)) viewFilter = "";
                toast("Removed from history: " + eAddr);
                fillDrawer();
                refresh(false);
            });
            btns.addView(del, new LinearLayout.LayoutParams(0, dp(42), 1));
            cardBox.addView(btns);
            // Tap card = see only this address's inbox.
            cardBox.setOnClickListener(v -> {
                viewFilter = eAddr; closeDrawer(); renderList(); refresh(false);
            });
            col.addView(cardBox);
        }
    }

    void recoverAddress(String eAddr, String eSid) {
        toast("Recovering " + eAddr + "...");
        apiJson("f=get_email_address&sid_token=" + enc(eSid),
            o -> {
                String na = o.optString("email_addr", "");
                String ns = o.optString("sid_token", "");
                if (!na.equals(eAddr)) {
                    toast("This address has expired on the server (about 1 hour life).");
                    return;
                }
                addr = na;
                if (!ns.isEmpty()) sid = ns; else sid = eSid;
                save();
                viewFilter = "";
                closeDrawer();
                if (addrTv != null) addrTv.setText(addr);
                setBusy(false);
                toast("Recovered: " + addr);
                refresh(false);
            },
            msg -> toast(msg));
    }

    void openSent(JSONObject mail) {
        inDetail = true;
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.WHITE);
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(dp(20), dp(24), dp(20), dp(24));
        sv.addView(r);
        Button back = btn("< Inbox", false);
        back.setOnClickListener(v -> { showHome(); refresh(false); });
        LinearLayout br = new LinearLayout(this);
        br.addView(back, new LinearLayout.LayoutParams(-2, dp(44)));
        r.addView(br);
        TextView subj = tv(mail.optString("mail_subject", "(no subject)"), 22, Color.BLACK, true);
        subj.setPadding(0, dp(16), 0, dp(6));
        r.addView(subj);
        r.addView(tv("From: SAMi Temp Mail <" + SENDER + ">  -  replies to " + mail.optString("_addr"), 13, BLUE, true));
        TextView toL = tv(mail.optString("mail_from"), 13, GREY, false);
        toL.setPadding(0, dp(4), 0, 0);
        r.addView(toL);
        long ts = mail.optLong("mail_timestamp") * 1000;
        if (ts > 0) {
            TextView dt = tv(new SimpleDateFormat("d MMM, h:mm a", Locale.US).format(new Date(ts)),
                    12, GREY, false);
            dt.setPadding(0, dp(4), 0, 0);
            r.addView(dt);
        }
        TextView body = tv(mail.optString("mail_excerpt"), 15, Color.BLACK, false);
        body.setPadding(0, dp(18), 0, 0);
        body.setTextIsSelectable(true);
        r.addView(body);
        setContentView(sv);
        r.setAlpha(0);
        r.animate().alpha(1).setDuration(300).start();
    }

    EditText field(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTypeface(font);
        e.setTextSize(16);
        e.setTextColor(Color.BLACK);
        e.setInputType(type);
        e.setBackground(card(0xFFF2F2F7, 12));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        return e;
    }

    void showCompose(String to, String subject) {
        if (addr.isEmpty() || sid.isEmpty()) { toast("Wait for your address to generate first"); return; }
        inCompose = true;
        inDetail = false;
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.WHITE);
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(dp(20), dp(24), dp(20), dp(24));
        sv.addView(r);
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Button cancel = btn("Cancel", false);
        cancel.setOnClickListener(v -> { showHome(); refresh(false); });
        top.addView(cancel, new LinearLayout.LayoutParams(-2, dp(44)));
        top.addView(tv("New Email", 20, Color.BLACK, true),
                new LinearLayout.LayoutParams(0, -2, 1));
        ProgressBar sendSpin = new ProgressBar(this);
        sendSpin.setVisibility(View.GONE);
        top.addView(sendSpin, new LinearLayout.LayoutParams(dp(22), dp(22)));
        Button send = btn("Send", true);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, dp(44));
        slp.leftMargin = dp(10);
        top.addView(send, slp);
        r.addView(top);

        TextView from = tv("From: SAMi Temp Mail <" + SENDER + ">", 14, GREY, false);
        from.setPadding(0, dp(18), 0, dp(12));
        r.addView(from);
        EditText toEt = field("To: email address",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        toEt.setSingleLine(true);
        toEt.setText(to);
        r.addView(toEt, new LinearLayout.LayoutParams(-1, -2));
        EditText subjEt = field("Subject", InputType.TYPE_CLASS_TEXT);
        subjEt.setSingleLine(true);
        subjEt.setText(subject);
        LinearLayout.LayoutParams sjl = new LinearLayout.LayoutParams(-1, -2);
        sjl.topMargin = dp(12);
        r.addView(subjEt, sjl);
        EditText bodyEt = field("Write your email...",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        bodyEt.setGravity(Gravity.TOP);
        bodyEt.setMinLines(8);
        LinearLayout.LayoutParams bdl = new LinearLayout.LayoutParams(-1, -2);
        bdl.topMargin = dp(12);
        r.addView(bodyEt, bdl);
        TextView err = tv("", 13, RED, false);
        err.setPadding(0, dp(12), 0, 0);
        err.setVisibility(View.GONE);
        r.addView(err);
        TextView note = tv("Sent via SAMi mail server so it reaches Gmail. "
                + "Replies go to your temp address " + addr
                + " and arrive in this inbox while it is alive (about 1 hour).", 12, GREY, false);
        note.setPadding(0, dp(14), 0, 0);
        r.addView(note);

        pendSend = send; pendSpin = sendSpin; pendErr = err; pendFrom = from;
        send.setOnClickListener(v -> {
            String t = toEt.getText().toString().trim().replaceAll("[<>\\s]", "");
            String sj = subjEt.getText().toString().trim();
            String bd = bodyEt.getText().toString().trim();
            if (!t.matches("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")) {
                err.setText("Enter a valid email address in the To field.");
                err.setVisibility(View.VISIBLE);
                return;
            }
            if (bd.isEmpty()) {
                err.setText("Write something in the email body first.");
                err.setVisibility(View.VISIBLE);
                return;
            }
            if (sending) return;
            pendTo = t; pendSubj = sj; pendBody = bd;
            setSending(true);
            if (pendErr != null) {
                pendErr.setTextColor(GREY);
                pendErr.setText("Connecting to mail server...");
                pendErr.setVisibility(View.VISIBLE);
            }
            attemptSend(0);
        });
        setContentView(sv);
        r.setAlpha(0);
        r.setTranslationY(dp(16));
        r.animate().alpha(1).translationY(0).setDuration(300).start();
    }


    void setSending(boolean on) {
        sending = on;
        if (pendSend != null) { pendSend.setEnabled(!on); pendSend.setText(on ? "Sending..." : "Send"); }
        if (pendSpin != null) pendSpin.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on && pendErr != null) pendErr.setVisibility(View.GONE);
    }

    void sendFailed(String msg) {
        setSending(false);
        if (pendErr != null) {
            pendErr.setTextColor(RED);
            pendErr.setText(msg + " Your draft is kept, tap Send to retry.");
            pendErr.setVisibility(View.VISIBLE);
        }
    }

    // Send via our proxy (Brevo). Reply-To = temp address, so replies
    // land in this inbox. Render free tier sleeps: long timeout + 1 retry.
    void attemptSend(int attempt) {
        new Thread(() -> {
            try {
                JSONObject payload = new JSONObject();
                payload.put("to", pendTo);
                payload.put("subject", pendSubj);
                payload.put("body", pendBody);
                payload.put("replyTo", addr);
                HttpURLConnection c = (HttpURLConnection) new URL(SEND_PROXY).openConnection();
                c.setConnectTimeout(20000);
                c.setReadTimeout(75000);
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("User-Agent", UA);
                c.getOutputStream().write(payload.toString().getBytes("UTF-8"));
                int code = c.getResponseCode();
                InputStream in = code >= 200 && code < 300
                        ? c.getInputStream() : c.getErrorStream();
                StringBuilder sb = new StringBuilder();
                if (in != null) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
                    String l;
                    while ((l = br.readLine()) != null) sb.append(l);
                }
                JSONObject o;
                try { o = new JSONObject(sb.toString()); }
                catch (Exception e) { o = new JSONObject(); }
                if (code >= 200 && code < 300 && o.optBoolean("ok", false)) {
                    h.post(() -> {
                        setSending(false);
                        JSONObject se = new JSONObject();
                        try {
                            se.put("to", pendTo);
                            se.put("subj", pendSubj.isEmpty() ? "(no subject)" : pendSubj);
                            se.put("body", pendBody);
                            se.put("from", addr);
                            se.put("ts", System.currentTimeMillis());
                        } catch (Exception ignored) {}
                        JSONArray nl = new JSONArray();
                        nl.put(se);
                        for (int i = 0; i < sentLog.length() && nl.length() < 50; i++)
                            nl.put(sentLog.opt(i));
                        sentLog = nl;
                        saveSentLog();
                        toast("Email sent to " + pendTo);
                        showHome();
                        refresh(false);
                    });
                } else if (attempt < 1 && (code >= 500 || code == 429)) {
                    h.post(() -> attemptSend(attempt + 1));
                } else {
                    String msg = o.optString("error", "");
                    if (msg.isEmpty()) msg = "Mail server error (HTTP " + code + ").";
                    final String fm = msg;
                    h.post(() -> sendFailed(fm));
                }
            } catch (Exception e) {
                if (attempt < 1) {
                    h.postDelayed(() -> attemptSend(attempt + 1), 1500);
                } else {
                    String msg = friendlyError(e);
                    h.post(() -> sendFailed(msg));
                }
            }
        }).start();
    }

    String stripHtml(String s) {
        return s.replaceAll("(?is)<script.*?</script>", " ")
                .replaceAll("(?is)<style.*?</style>", " ")
                .replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ").replace("&amp;", "&")
                .replaceAll("\\s+", " ");
    }

    interface RawCb { void ok(String raw); }
    interface JsonCb { void ok(JSONObject o); }
    interface ErrCb { void err(String msg); }

    String friendlyError(Exception e) {
        if (e instanceof UnknownHostException || e instanceof ConnectException)
            return "No internet connection.";
        if (e instanceof SocketTimeoutException)
            return "Connection timed out.";
        if (e instanceof IOException && e.getMessage() != null
                && e.getMessage().startsWith("HTTP"))
            return "Mail server error (" + e.getMessage() + ").";
        return "Network error.";
    }

    // Raw request with browser UA, timeouts, one automatic retry.
    void apiRaw(String q, RawCb cb, ErrCb err) { apiRaw(q, cb, err, 0); }

    void apiRaw(String q, RawCb cb, ErrCb err, int attempt) {
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(API + "?" + q).openConnection();
                c.setConnectTimeout(12000);
                c.setReadTimeout(12000);
                c.setRequestProperty("User-Agent", UA);
                c.setRequestProperty("Accept", "application/json, text/plain, */*");
                int code = c.getResponseCode();
                InputStream in = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
                StringBuilder sb = new StringBuilder();
                if (in != null) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
                    String l;
                    while ((l = br.readLine()) != null) sb.append(l);
                }
                if (code < 200 || code >= 300) throw new IOException("HTTP " + code);
                String raw = sb.toString();
                h.post(() -> cb.ok(raw));
            } catch (Exception e) {
                if (attempt < 1) {
                    h.postDelayed(() -> apiRaw(q, cb, err, attempt + 1), 800);
                } else {
                    String msg = friendlyError(e);
                    h.post(() -> err.err(msg));
                }
            }
        }).start();
    }

    // JSON request; parse failures get their own message, never "network error".
    void apiJson(String q, JsonCb cb, ErrCb err) {
        apiRaw(q, raw -> {
            try {
                cb.ok(new JSONObject(raw));
            } catch (Exception e) {
                err.err("Mail server sent an unexpected reply.");
            }
        }, err);
    }

    @Override public void onBackPressed() {
        if (drawerOpen) closeDrawer();
        else if (inCompose || inDetail) { showHome(); refresh(false); }
        else super.onBackPressed();
    }
}
