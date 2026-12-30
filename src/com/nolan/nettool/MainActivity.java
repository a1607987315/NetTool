package com.nolan.nettool;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.*;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.database.Cursor;
import android.provider.OpenableColumns;
import android.os.*;
import android.text.*;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;

public class MainActivity extends Activity {
    private static int BG=0xFFF2F2F5, CARD=0xFFFFFFFF, TEXT=0xFF191919, BLUE=0xFF2F7CF6,
        GREY=0xFFEEF0F3, MUTED=0xFF8E9299, GREEN=0xFF2FB457, RED=0xFFF04438, DARK=0xFF191919;
    private boolean darkMode=false;
    private int themeMode=0; // 0 跟随系统 / 1 浅色 / 2 深色
    private boolean systemDark(){
        int m=getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return m==android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }
    private String themeModeLabel(){ return themeMode==1?"浅色":themeMode==2?"深色":"跟随系统"; }
    // 深色下把浅色 pastel 底座/徽章换成深色低饱和版，集中一处适配，
    // 免得每个图标/卡片单独漏改（工具页、应用管理截图同类问题）
    private int adaptBg(int c){
        if(!darkMode) return c;
        switch(c){
            case 0xFFE3EEFF: case 0xFFEAF2FF: return 0xFF24344D; // 蓝
            case 0xFFDCE8FA: return 0xFF33415E; // 蓝按下
            case 0xFFE4F6EA: return 0xFF1E3A2A; // 绿
            case 0xFFFFF1DE: case 0xFFFFE1B8: return 0xFF3D2E1A; // 橙
            case 0xFFF1E9FF: return 0xFF322A4D; // 紫
            case 0xFFFFE8E5: return 0xFF422626; // 红
            case 0xFFEEF0F3: return 0xFF2A2A33; // 灰
            default: return c;
        }
    }
    private int adaptFg(int c){
        if(!darkMode) return c;
        if(c==0xFF191919) return 0xFFE8EAED;
        if(c==0xFF64748B||c==0xFF3A3F47) return 0xFFB9C0CC;
        if(c==0xFFB3261E) return 0xFFFF9D94;
        return c;
    }
    private void applyThemeColors(){
        if(darkMode){ BG=0xFF121218; CARD=0xFF1E1E26; TEXT=0xFFF2F2F5; GREY=0xFF2A2A33; MUTED=0xFF9A9EA8; DARK=0xFF0D0D10; }
        else{ BG=0xFFF2F2F5; CARD=0xFFFFFFFF; TEXT=0xFF191919; GREY=0xFFEEF0F3; MUTED=0xFF8E9299; DARK=0xFF191919; }
    }
    private EditText ipEt, portEt, cmdEt;
    private TextView statusTv, outputTv, noteTv;
    private ScrollView scroll;
    private Button telnetTab, adbTab, connectBtn;
    private LinearLayout quickRow;
    private boolean adbMode=false;
    private volatile boolean connecting=false;
    private volatile int connectGen=0;
    private TelnetClient telnet;
    private AdbClient adb;
    private Handler handler=new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private int historyIdx=0;
    private Uri pickedApk=null;
    private List<ScriptStore.Script> scripts=new ArrayList<ScriptStore.Script>();
    private int selectedScript=-1;
    private LinearLayout scriptRow;
    private TextView scriptSelTv;
    private View[] pages=new View[6]; private FrameLayout rootLayout; private View navView; private TextView appHintTv; private View[] navBtns=new View[4]; private TextView[] navLabels=new TextView[4]; private ModuleIcon[] navIcons=new ModuleIcon[4]; private int curPage=1; private int pageReturn=0; // 非底栏页（系统日志等）返回的上级主页面
    private byte[] pendingPull=null; private String pendingPullName=""; private String pushDestDir="/sdcard/Download/";
    private ArrayAdapter<String> appAdapter; private List<String> appPkgs=new ArrayList<String>(); private boolean appSystem=false;
    private final Map<String,String> appLabels=new HashMap<String,String>();
    private volatile boolean desktopBusy=false; private volatile boolean keepaliveBusy=false;
    // ADB 常连: once the user connects ADB (or opens it via Telnet) the
    // supervisor keeps it alive — idle ping, auto-reconnect with backoff
    // after adbd restarts/drops, Telnet re-kick as last resort — until
    // the user explicitly taps 断开. Telnet and ADB coexist: connecting
    // or cancelling one never closes the other.
    private volatile boolean adbWanted=false, connectingMode=false;
    private volatile String adbWantIp=null, telnetIp=null;
    private volatile int adbWantPort=5555, adbReconnectFails=0;
    private volatile long adbNextRetryMs=0, lastTelnetKickMs=0;
    private PowerManager.WakeLock adbWakeLock;
    private WifiManager.WifiLock adbWifiLock;
    private TextView deviceStatusTv;
    private String appFilter="";
    private List<View> toolItems=new ArrayList<View>();
    private List<View> toolChrome=new ArrayList<View>();
    private View toolQuickCard;
    // settings row subtitles, updated in place so toggling/saving never
    // rebuilds the settings page (rebuild reset its scroll to the top)
    private TextView setAdbPortSub, setTelnetPortSub, setScanSub, setAutoUpdateSub, setDarkSub;
    private TextView rowSub(View row){ return row==null?null:(TextView)row.findViewWithTag("rowSub"); }
    private volatile boolean guardOn=false; private String guardPkg="", guardComp="";

    private String appVersion(){
        try{return getPackageManager().getPackageInfo(getPackageName(),0).versionName;}
        catch(Exception e){return "?";}
    }
    private int appVersionCode(){
        try{return getPackageManager().getPackageInfo(getPackageName(),0).versionCode;}
        catch(Exception e){return 0;}
    }
    private int dp(int v){return (int)(v*getResources().getDisplayMetrics().density+0.5f);}
    private GradientDrawable rounded(int color,int radius){
        // Material 3 shape scale: large cards 28dp, buttons/inputs/chips
        // full capsule. Centralised so every page/dialog follows, and
        // dark mode keeps working through adaptBg().
        int r=radius>=22?28:(radius>=14?24:radius);
        GradientDrawable g=new GradientDrawable(); g.setColor(adaptBg(color)); g.setCornerRadius(dp(r)); return g;
    }
    private void setBg(View v,int color){ v.setBackground(rounded(color,16)); }
    private GradientDrawable gradBg(){
        GradientDrawable g=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{0xFF2F7CF6,0xFF5AA2FF});
        g.setCornerRadius(dp(18)); return g;
    }
    private void primary(Button b){ b.setBackground(gradBg()); b.setTextColor(Color.WHITE); }
    private LinearLayout header(String en,String cn){
        LinearLayout h=new LinearLayout(this); h.setOrientation(LinearLayout.VERTICAL);
        TextView e=tv(en,12,true); e.setTextColor(BLUE); e.setLetterSpacing(0.12f); h.addView(e);
        TextView t=tv(cn,30,true); t.setPadding(0,0,0,dp(2)); h.addView(t);
        return h;
    }
    private LinearLayout section(String en,String cn){
        LinearLayout h=new LinearLayout(this); h.setOrientation(LinearLayout.VERTICAL);
        h.setPadding(0,dp(18),0,dp(10));
        TextView e=tv(en,11,true); e.setTextColor(BLUE); e.setLetterSpacing(0.12f); h.addView(e);
        h.addView(tv(cn,22,true));
        return h;
    }
    private LinearLayout whiteCard(){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(rounded(CARD,26)); c.setElevation(dp(2));
        c.setPadding(dp(16),dp(16),dp(16),dp(16)); return c;
    }

    /** Original module icons, drawn by hand on Canvas: every module gets its
        own line pictogram on an asymmetric leaf-corner tile (big radius on
        two opposite corners, small on the other two) with a copper accent.
        No icon fonts, no borrowed glyphs. */
    private class ModuleIcon extends View {
        private final String kind; private int tile, fg;
        ModuleIcon(String kind,int tile,int fg){ super(MainActivity.this);
            this.kind=kind; this.tile=adaptBg(tile); this.fg=adaptFg(fg); setClickable(false); setFocusable(false); }
        void setColors(int tile,int fg){ this.tile=adaptBg(tile); this.fg=adaptFg(fg); invalidate(); }
        private android.graphics.Paint paint(int color,boolean fill,float w){
            android.graphics.Paint pt=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            pt.setColor(color); pt.setStyle(fill?android.graphics.Paint.Style.FILL:android.graphics.Paint.Style.STROKE);
            pt.setStrokeWidth(w); pt.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            pt.setStrokeJoin(android.graphics.Paint.Join.ROUND); return pt; }
        @Override protected void onDraw(android.graphics.Canvas cv){
            float w=getWidth(), h=getHeight(), u=Math.min(w,h)/48f;
            if(tile!=Color.TRANSPARENT){
                android.graphics.Path tp=new android.graphics.Path();
                float r1=15*u, r2=5*u;
                tp.addRoundRect(new android.graphics.RectF(0,0,w,h),
                    new float[]{r1,r1,r2,r2,r1,r1,r2,r2},android.graphics.Path.Direction.CW);
                cv.drawPath(tp,paint(tile,true,0));
            }
            int accent=(fg==0xFFFF8A2A||fg==0xFFF97316)?0xFF2F7CF6:0xFFFF8A2A;
            android.graphics.Paint p=paint(fg,false,2.6f), a=paint(accent,false,2.6f),
                pf=paint(fg,true,0), af=paint(accent,true,0);
            cv.save(); cv.translate((w-48*u)/2,(h-48*u)/2); cv.scale(u,u);
            drawKind(cv,kind,p,a,pf,af);
            cv.restore();
        }
        private void ln(android.graphics.Canvas c,android.graphics.Paint p,float x1,float y1,float x2,float y2){c.drawLine(x1,y1,x2,y2,p);}
        private void rr(android.graphics.Canvas c,android.graphics.Paint p,float x1,float y1,float x2,float y2,float r){
            c.drawRoundRect(new android.graphics.RectF(x1,y1,x2,y2),r,r,p);}
        private void ci(android.graphics.Canvas c,android.graphics.Paint p,float x,float y,float r){c.drawCircle(x,y,r,p);}
        private void arc(android.graphics.Canvas c,android.graphics.Paint p,float x1,float y1,float x2,float y2,float st,float sw){
            c.drawArc(new android.graphics.RectF(x1,y1,x2,y2),st,sw,false,p);}
        private void drawKind(android.graphics.Canvas c,String k,android.graphics.Paint p,android.graphics.Paint a,
                              android.graphics.Paint pf,android.graphics.Paint af){
            int accent=(fg==0xFFFF8A2A||fg==0xFFF97316)?0xFF2F7CF6:0xFFFF8A2A;
            if(k.equals("remote")){ rr(c,p,17,7,31,41,6); ci(c,p,24,24,6); ci(c,af,24,24,2);
                ci(c,af,24,13,1.8f); ln(c,p,21,35,27,35); }
            else if(k.equals("screenshot")){ ln(c,p,10,18,10,12); ln(c,p,10,12,16,12);
                ln(c,p,32,12,38,12); ln(c,p,38,12,38,18); ln(c,p,38,30,38,36); ln(c,p,38,36,32,36);
                ln(c,p,16,36,10,36); ln(c,p,10,36,10,30); ci(c,p,24,24,6); ci(c,af,24,24,2.2f); }
            else if(k.equals("adb")){ // signal arcs over an on-toggle: switch it on, wirelessly
                android.graphics.Paint P=paint(fg,false,3.2f), A=paint(accent,false,3f);
                arc(c,P,15,6,33,24,210,120); arc(c,A,18.5f,9.5f,29.5f,20.5f,210,120);
                ci(c,af,24,15,2.2f);
                rr(c,P,9,25,39,40,7.5f); ln(c,p,14.5f,32.5f,23,32.5f); ci(c,af,31.5f,32.5f,4.6f); }
            else if(k.equals("shell")){ rr(c,p,8,11,40,37,5); ln(c,a,15,19,21,24); ln(c,a,21,24,15,29);
                ln(c,p,24,30,33,30); }
            else if(k.equals("apps")){ rr(c,p,11,11,22,22,3); rr(c,a,26,11,37,22,3);
                rr(c,a,11,26,22,37,3); rr(c,p,26,26,37,37,3); }
            else if(k.equals("files")){ android.graphics.Path f=new android.graphics.Path();
                f.moveTo(9,15); f.lineTo(20,15); f.lineTo(24,20); f.lineTo(39,20); f.lineTo(39,37); f.lineTo(9,37); f.close();
                c.drawPath(f,p); ln(c,a,17,29,31,29); ln(c,a,27,25,31,29); ln(c,a,27,33,31,29); }
            else if(k.equals("local")){ rr(c,p,9,12,20,36,4); ln(c,p,13,32,16,32);
                ln(c,a,23,24,30,24); ln(c,a,27,20,30,24); ln(c,a,27,28,30,24);
                rr(c,p,32,15,41,31,3); ln(c,p,35,35,38,35); }
            else if(k.equals("log")){ rr(c,p,14,8,34,40,4); ln(c,p,19,17,29,17); ln(c,a,19,24,29,24);
                ln(c,p,19,31,25,31); ci(c,af,31,35,2); }
            else if(k.equals("desktop")){ rr(c,p,8,13,40,33,4); ln(c,p,18,39,30,39); ln(c,p,24,33,24,39);
                android.graphics.Path t=new android.graphics.Path();
                t.moveTo(21,19); t.lineTo(29,23); t.lineTo(21,27); t.close(); c.drawPath(t,af); }
            else if(k.equals("guard")){ android.graphics.Path sh=new android.graphics.Path();
                sh.moveTo(24,8); sh.lineTo(37,13); sh.lineTo(37,24); sh.quadTo(37,35,24,41);
                sh.quadTo(11,35,11,24); sh.lineTo(11,13); sh.close(); c.drawPath(sh,p);
                ln(c,a,18,24,22,28); ln(c,a,22,28,30,19); }
            else if(k.equals("slim")){ rr(c,p,11,12,37,20,3); rr(c,p,11,24,37,32,3);
                ci(c,af,35,36,6); ln(c,paint(0xFFFFFFFF,false,2.6f),32,36,38,36); }
            else if(k.equals("restore")){ arc(c,p,12,12,38,38,40,280);
                ln(c,a,36,9,38,17); ln(c,a,30,13,38,17); rr(c,p,19,20,29,30,2); }
            else if(k.equals("install")){ ln(c,a,24,9,24,26); ln(c,a,17,20,24,27); ln(c,a,31,20,24,27);
                ln(c,p,11,33,11,39); ln(c,p,11,39,37,39); ln(c,p,37,39,37,33); }
            else if(k.equals("channel")){ ci(c,pf,13,24,3); ci(c,af,24,14,3); ci(c,pf,35,24,3); ci(c,af,24,34,3);
                ln(c,p,15,22,22,16); ln(c,p,26,16,33,22); ln(c,p,33,26,26,32); ln(c,p,22,32,15,26); }
            else if(k.equals("autostart")){ // app list rows over an on-toggle: which apps may start
                android.graphics.Paint P=paint(fg,false,3.2f), A=paint(accent,false,3.2f);
                rr(c,P,9,8,17,16,2.5f); ln(c,P,21,12,36,12);
                android.graphics.Path play=new android.graphics.Path();
                play.moveTo(11.2f,10.2f); play.lineTo(15,12); play.lineTo(11.2f,13.8f); play.close();
                c.drawPath(play,af);
                rr(c,A,9,20,17,28,2.5f); ln(c,P,21,24,31,24); ci(c,pf,13,24,1.8f);
                rr(c,P,10,33,38,42,4.5f); ln(c,A,15,37.5f,23,37.5f); ci(c,af,32.5f,37.5f,3.6f); }
            else if(k.equals("emergency")){ ci(c,p,24,24,14); ci(c,a,24,24,6);
                ln(c,p,15,15,20,20); ln(c,p,33,15,28,20); ln(c,p,15,33,20,28); ln(c,p,33,33,28,28); }
            else if(k.equals("reboot")){ // circular arrow around a power symbol: restart
                android.graphics.Paint P=paint(fg,false,3.4f), A=paint(accent,false,3.4f);
                arc(c,P,8.5f,8.5f,39.5f,39.5f,40,280);
                ln(c,P,29.3f,11.6f,35.9f,14); ln(c,P,34.5f,7.5f,35.9f,14);
                arc(c,A,17,19,31,33,-50,280); ln(c,A,24,15,24,24); }
            else if(k.equals("password")){ ci(c,p,18,24,8); ln(c,a,24,24,38,24);
                ln(c,a,33,24,33,30); ln(c,a,38,24,38,31); ci(c,af,18,24,2.2f); }
            else if(k.equals("port")){ rr(c,p,13,18,35,38,5); ln(c,a,19,18,19,10); ln(c,a,29,18,29,10);
                ci(c,pf,19,28,2); ci(c,pf,29,28,2); }
            else if(k.equals("telnet")){ ci(c,pf,13,35,3.4f); ci(c,af,35,13,3.4f);
                android.graphics.Path cv2=new android.graphics.Path();
                cv2.moveTo(15,32); cv2.quadTo(15,15,32,15); c.drawPath(cv2,p);
                arc(c,a,24,24,40,40,180,90); }
            else if(k.equals("scan")){ ci(c,p,21,21,10); ln(c,a,28,28,38,38); ci(c,af,21,21,2.4f);
                arc(c,p,14,14,28,28,-140,80); }
            else if(k.equals("connect")){ arc(c,p,9,15,27,33,90,180); arc(c,a,21,15,39,33,-90,180);
                ci(c,pf,18,24,2.2f); ci(c,af,30,24,2.2f); }
            else if(k.equals("update")){ // two chasing arcs with arrowheads: refresh / sync
                android.graphics.Paint P=paint(fg,false,3.4f), A=paint(accent,false,3.4f);
                arc(c,P,11,11,37,37,185,150); arc(c,P,11,11,37,37,5,150);
                ln(c,A,30.3f,17.4f,36.6f,18.7f); ln(c,A,36.6f,18.7f,36.5f,12.2f);
                ln(c,A,17.7f,30.6f,11.4f,29.3f); ln(c,A,11.4f,29.3f,11.5f,35.8f); }
            else if(k.equals("autoupdate")){ // circular arrow around a check: auto, done for you
                android.graphics.Paint P=paint(fg,false,3.4f), A=paint(accent,false,3.8f);
                arc(c,P,11,11,37,37,45,285);
                ln(c,P,31,19,37,20.5f); ln(c,P,37,20.5f,38,14.8f);
                ln(c,A,16.5f,25.5f,21,30); ln(c,A,21,30,28,21); }
            else if(k.equals("tools")){ ln(c,p,12,16,36,16); ci(c,af,29,16,3.4f);
                ln(c,p,12,24,36,24); ci(c,pf,18,24,3.4f);
                ln(c,p,12,32,36,32); ci(c,af,25,32,3.4f); }
            else if(k.equals("settings")){ ci(c,p,24,24,7); ci(c,af,24,24,2.4f);
                for(int i=0;i<8;i++){ double an=i*Math.PI/4;
                    ln(c,p,24+(float)(11*Math.cos(an)),24+(float)(11*Math.sin(an)),
                           24+(float)(15*Math.cos(an)),24+(float)(15*Math.sin(an))); } }
            else if(k.equals("device")){ rr(c,p,9,16,39,34,4); ln(c,p,19,40,29,40);
                arc(c,a,17,7,31,21,200,140); ci(c,af,24,14,2); }
            else { ci(c,p,24,24,12); ci(c,af,24,24,3); }
        }
    }
    private ModuleIcon moduleIcon(String kind,int tile,int fg){ return new ModuleIcon(kind,tile,fg); }
    private View featureCard(String kind,int iconBg,int iconColor,String title,String sub,View.OnClickListener l){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        c.setBackground(rounded(CARD,24)); c.setElevation(dp(2));
        c.setPadding(dp(12),dp(14),dp(8),dp(14)); c.setClickable(true); c.setFocusable(true);
        c.setOnClickListener(l);
        c.addView(moduleIcon(kind,iconBg,iconColor),new LinearLayout.LayoutParams(dp(44),dp(44)));
        LinearLayout tx=new LinearLayout(this); tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(8),0,0,0);
        TextView t=tv(title,15,true); t.setSingleLine(true);
        t.setAutoSizeTextTypeUniformWithConfiguration(11,15,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        tx.addView(t,new LinearLayout.LayoutParams(-1,-2));
        TextView st=tv(sub,11,false); st.setTextColor(MUTED); st.setSingleLine(true);
        st.setEllipsize(android.text.TextUtils.TruncateAt.END); tx.addView(st);
        c.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
        return c;
    }
    private View listRow(String kind,int iconBg,int iconColor,String title,String sub,View.OnClickListener l){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL); c.setPadding(dp(16),dp(13),dp(14),dp(13));
        c.setClickable(true); c.setFocusable(true); c.setOnClickListener(l);
        c.addView(moduleIcon(kind,iconBg,iconColor),new LinearLayout.LayoutParams(dp(46),dp(46)));
        LinearLayout tx=new LinearLayout(this); tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(12),0,0,0);
        TextView lt=tv(title,16,true); lt.setSingleLine(true);
        lt.setAutoSizeTextTypeUniformWithConfiguration(12,16,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
        tx.addView(lt,new LinearLayout.LayoutParams(-1,-2));
        TextView st=tv(sub,12,false); st.setTag("rowSub"); st.setTextColor(MUTED); st.setSingleLine(true);
        st.setEllipsize(android.text.TextUtils.TruncateAt.END); tx.addView(st);
        c.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
        TextView arrow=tv("›",22,false); arrow.setTextColor(MUTED); c.addView(arrow);
        return c;
    }
    private void addPair(LinearLayout parent,View a,View b){
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(a,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
        lp.setMargins(dp(12),0,0,0); row.addView(b,lp);
        parent.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),0,12));
    }
    private View.OnClickListener go(final int page){
        return new View.OnClickListener(){public void onClick(View v){showPage(page);}};
    }
    private LinearLayout.LayoutParams margins(LinearLayout.LayoutParams lp,int t,int b){
        lp.setMargins(0,dp(t),0,dp(b)); return lp;
    }

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        prefs=getSharedPreferences("nettool",MODE_PRIVATE);
        themeMode=prefs.getInt("theme_mode",0);
        darkMode=themeMode==2||(themeMode==0&&systemDark());
        applyThemeColors();
        setTheme(darkMode?android.R.style.Theme_Material_NoActionBar
                          :android.R.style.Theme_Material_Light_NoActionBar);
        getWindow().setStatusBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(darkMode?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(BG); col.setPadding(dp(14),dp(4),dp(14),dp(8));

        LinearLayout titleRow=new LinearLayout(this); titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleTx=new LinearLayout(this); titleTx.setOrientation(LinearLayout.HORIZONTAL);
        titleTx.setGravity(Gravity.CENTER_VERTICAL);
        titleTx.addView(tv("设备连接",24,true));
        TextView netTv=tv("盒子管家",11,true); netTv.setTextColor(BLUE); netTv.setLetterSpacing(0.12f);
        netTv.setPadding(dp(8),dp(6),0,0); titleTx.addView(netTv);
        titleRow.addView(titleTx,new LinearLayout.LayoutParams(0,-2,1));
        TextView verTv=tv("v"+appVersion(),13,true); verTv.setSingleLine(true); verTv.setTextColor(BLUE);
        verTv.setBackground(rounded(darkMode?0xFF24344D:0xFFE3EEFF,16)); verTv.setPadding(dp(12),dp(4),dp(12),dp(4));
        verTv.setMinHeight(dp(32)); verTv.setGravity(Gravity.CENTER);
        verTv.setContentDescription("版本号，点此检查更新");
        if(Build.VERSION.SDK_INT>=26) verTv.setTooltipText("点此检查更新");
        verTv.setOnClickListener(new View.OnClickListener(){public void onClick(View v){updateDialog();}});
        titleRow.addView(verTv,new LinearLayout.LayoutParams(-2,-2));
        col.addView(titleRow);
        TextView hint=tv("唤醒通道（原 Telnet）登录后点「开调试」，自动连调试通道（原 ADB）并保持常连",11,false);
        hint.setTextColor(MUTED); hint.setSingleLine(true); hint.setPadding(dp(2),0,0,dp(2)); col.addView(hint);

        // segmented mode switch
        LinearLayout tabs=new LinearLayout(this); tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(rounded(GREY,18)); tabs.setPadding(dp(3),dp(3),dp(3),dp(3));
        telnetTab=btn("唤醒通道",new View.OnClickListener(){public void onClick(View v){setMode(false);}});
        adbTab=btn("调试通道",new View.OnClickListener(){public void onClick(View v){setMode(true);}});
        tabs.addView(telnetTab,new LinearLayout.LayoutParams(0,dp(32),1));
        tabs.addView(adbTab,new LinearLayout.LayoutParams(0,dp(32),1));
        col.addView(tabs,margins(new LinearLayout.LayoutParams(-1,-2),2,4));

        // connection card
        LinearLayout card=whiteCard(); card.setPadding(dp(10),dp(8),dp(10),dp(6));
        LinearLayout addr=new LinearLayout(this); addr.setOrientation(LinearLayout.HORIZONTAL);
        ipEt=edit(prefs.getString("ip","192.168.10."),"机顶盒 IP");
        ipEt.setInputType(InputType.TYPE_CLASS_TEXT);
        portEt=edit("23","端口");
        portEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams ipLp=new LinearLayout.LayoutParams(0,dp(38),3);
        ipLp.setMargins(0,0,dp(8),0); addr.addView(ipEt,ipLp);
        addr.addView(portEt,new LinearLayout.LayoutParams(0,dp(38),1));
        card.addView(addr);
        noteTv=tv("",12,true); noteTv.setSingleLine(true);
        noteTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        noteTv.setTextColor(BLUE); noteTv.setPadding(dp(2),dp(4),dp(2),0);
        noteTv.setVisibility(View.GONE);
        card.addView(noteTv);
        ipEt.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){ refreshNote(); }
            public void afterTextChanged(Editable s){}
        });
        refreshNote();

        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        connectBtn=btn("连接",new View.OnClickListener(){public void onClick(View v){toggleConnect();}});
        Button hist=btn("历史",new View.OnClickListener(){public void onClick(View v){historyDialog();}});
        Button probe=btn("探测",new View.OnClickListener(){public void onClick(View v){probeDialog();}});
        Button toAdb=btn("切调试",new View.OnClickListener(){public void onClick(View v){
            setMode(true); if(!adbWanted&&(adb==null||!adb.connected)) toggleConnect();
        }});
        addWeightedH(row,connectBtn,36); addWeightedH(row,hist,36); addWeightedH(row,probe,36); addWeightedH(row,toAdb,36);
        card.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),4,0));
        statusTv=tv("未连接",12,false); statusTv.setSingleLine(true); statusTv.setTextColor(MUTED);
        card.addView(statusTv);
        col.addView(card);

        quickRow=new LinearLayout(this); quickRow.setOrientation(LinearLayout.HORIZONTAL);
        col.addView(quickRow,margins(new LinearLayout.LayoutParams(-1,-2),4,0));
        buildQuickButtons();

        loadScripts();
        scriptSelTv=tv("脚本（点选后执行）",12,true); scriptSelTv.setSingleLine(true); scriptSelTv.setPadding(dp(2),dp(3),dp(2),dp(1)); col.addView(scriptSelTv);
        HorizontalScrollView hs=new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        scriptRow=new LinearLayout(this); scriptRow.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(scriptRow); col.addView(hs);
        LinearLayout srow=new LinearLayout(this); srow.setOrientation(LinearLayout.HORIZONTAL);
        Button runBtn=btn("执行",new View.OnClickListener(){public void onClick(View v){runSelectedScript();}});
        primary(runBtn);
        addWeightedH(srow,runBtn,36);
        addWeightedH(srow,btn("新建",new View.OnClickListener(){public void onClick(View v){editScript(-1,"","");}}),36);
        addWeightedH(srow,btn("导入",new View.OnClickListener(){public void onClick(View v){pickScript();}}),36);
        addWeightedH(srow,btn("编辑",new View.OnClickListener(){public void onClick(View v){
            if(selectedScript>=0&&selectedScript<scripts.size())
                editScript(selectedScript,scripts.get(selectedScript).name,scripts.get(selectedScript).content);
            else append("[先点选一条脚本]\n");}}),36);
        addWeightedH(srow,btn("更多",new View.OnClickListener(){public void onClick(View v){
            new AlertDialog.Builder(MainActivity.this).setTitle("脚本操作")
            .setItems(new String[]{"删除","导出","分享"},new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    if(w==0)deleteSelectedScript(); else if(w==1)exportSelectedScript(); else shareSelectedScript();}}).show();}}),36);
        col.addView(srow,margins(new LinearLayout.LayoutParams(-1,-2),4,0));
        buildScriptButtons();
        handler.postDelayed(adbKeepalive,2000);

        scroll=new ScrollView(this);
        outputTv=new TextView(this); outputTv.setTextColor(0xFFE8EAED); outputTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,13);
        outputTv.setPadding(dp(12),dp(10),dp(12),dp(10));
        outputTv.setTypeface(android.graphics.Typeface.MONOSPACE);
        outputTv.setTextIsSelectable(true);
        scroll.addView(outputTv);
        scroll.setMinimumHeight(dp(220)); scroll.setBackground(rounded(DARK,24)); col.addView(scroll,margins(new LinearLayout.LayoutParams(-1,0,1),5,0));

        LinearLayout cmdRow=new LinearLayout(this); cmdRow.setOrientation(LinearLayout.HORIZONTAL);
        cmdEt=edit("","输入命令，如 id / getprop ro.product.model");
        cmdEt.setImeOptions(EditorInfo.IME_ACTION_SEND);
        cmdEt.setOnEditorActionListener(new TextView.OnEditorActionListener(){
            public boolean onEditorAction(TextView v,int id,KeyEvent e){
                sendCmd(cmdEt.getText().toString()); return true;}});
        Button send=btn("发送",new View.OnClickListener(){public void onClick(View v){sendCmd(cmdEt.getText().toString());}});
        primary(send);
        LinearLayout.LayoutParams cmdLp=new LinearLayout.LayoutParams(0,dp(38),3);
        cmdLp.setMargins(0,0,dp(8),0); cmdRow.addView(cmdEt,cmdLp);
        cmdRow.addView(send,new LinearLayout.LayoutParams(0,dp(38),1));
        col.addView(cmdRow,margins(new LinearLayout.LayoutParams(-1,-2),5,0));

        LinearLayout row2=new LinearLayout(this); row2.setOrientation(LinearLayout.HORIZONTAL);
        addWeightedH(row2,btn("系统日志",new View.OnClickListener(){public void onClick(View v){systemLogDialog();}}),36);
        addWeightedH(row2,btn("装APK",new View.OnClickListener(){public void onClick(View v){installApkMenu();}}),36);
        addWeightedH(row2,btn("调试密码",new View.OnClickListener(){public void onClick(View v){zteCalcDialog();}}),36);
        addWeightedH(row2,btn("清屏",new View.OnClickListener(){public void onClick(View v){outputTv.setText("");}}),36);
        col.addView(row2,margins(new LinearLayout.LayoutParams(-1,dp(36)),4,0));
        // 截图/扫局域网/设备摘要/桌面安装在工具页已有，连接页不再重复放，空间留给终端

        pages[1]=col; pages[0]=buildHomePage(); pages[2]=buildAppsPage(); pages[3]=buildSettingsPage(); pages[4]=buildRemotePage(); pages[5]=buildLogPage();
        FrameLayout root=new FrameLayout(this); rootLayout=root; root.setBackgroundColor(BG);
        for(View pg:pages){ pg.setVisibility(View.GONE); root.addView(pg,new FrameLayout.LayoutParams(-1,-1)); }
        col.setPadding(dp(14),dp(4),dp(14),dp(80));
        // bottom navigation (white floating bar, overlay, does not squeeze terminal)
        LinearLayout nav=new LinearLayout(this); nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setPadding(dp(8),dp(8),dp(8),dp(8));
        GradientDrawable glass=new GradientDrawable(); glass.setColor(darkMode?0xF21E1E26:0xF2FFFFFF);
        glass.setCornerRadius(dp(28));
        nav.setBackground(glass); nav.setElevation(dp(10));
        // 连接放第一位（启动默认页），工具靠后：连接 / 应用 / 工具 / 设置
        String[] navNames={"连接","应用","工具","设置"};
        String[] navKinds={"connect","apps","tools","settings"};
        int[] navOrder={1,2,0,3};
        for(int i=0;i<4;i++){ final int idx=navOrder[i];
            LinearLayout nb=new LinearLayout(this); nb.setOrientation(LinearLayout.VERTICAL);
            nb.setGravity(Gravity.CENTER); nb.setClickable(true); nb.setFocusable(true);
            nb.setContentDescription(navNames[i]);
            nb.setOnClickListener(new View.OnClickListener(){public void onClick(View v){showPage(idx);}});
            ModuleIcon ni=moduleIcon(navKinds[i],Color.TRANSPARENT,MUTED);
            nb.addView(ni,new LinearLayout.LayoutParams(dp(26),dp(26)));
            TextView nl=tv(navNames[i],11,true); nl.setGravity(Gravity.CENTER); nl.setTextColor(MUTED);
            nb.addView(nl);
            navBtns[idx]=nb; navIcons[idx]=ni; navLabels[idx]=nl;
            LinearLayout.LayoutParams nlp=new LinearLayout.LayoutParams(0,dp(52),1);
            if(i>0)nlp.setMargins(dp(4),0,0,0);
            nav.addView(nb,nlp);
        }
        FrameLayout.LayoutParams navLp=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
        navLp.setMargins(dp(18),0,dp(18),dp(14));
        navView=nav; root.addView(nav,navLp);
        setContentView(root);
        showPage(1); // 启动默认连接页
        setMode(false);
        if(prefs.getBoolean("auto_update",true))
            handler.postDelayed(new Runnable(){public void run(){checkUpdate(false);}},2000);
        append("盒子管家 "+appVersion()+"。不知道盒子唤醒通道是哪个端口先点「探测」扫常见端口（23/3000/2323/5555…），以收到回显为准，点结果自动填端口。连接收到回显才算连上，无响应会报错。唤醒通道登录后点「开调试」会自动连调试通道并保持常连（断了自动重连，调试服务重启也能恢复），点「断开」才停。调试通道连上后点「装APK」可选文件、填手机本地路径或盒子路径自动安装。\n");
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration cfg){
        super.onConfigurationChanged(cfg);
        if(themeMode==0){
            boolean nd=systemDark();
            if(nd!=darkMode) recreate();
        }
    }
    private static String macHex(String s){
        if(s==null) return "";
        StringBuilder b=new StringBuilder();
        for(int i=0;i<s.length();i++){
            char c=Character.toUpperCase(s.charAt(i));
            if((c>='0'&&c<='9')||(c>='A'&&c<='F')) b.append(c);
        }
        return b.toString();
    }
    private static String formatMacInput(String raw){
        StringBuilder b=new StringBuilder();
        for(int i=0;i<raw.length();i++){
            if(i>0&&i%2==0) b.append(':');
            b.append(raw.charAt(i));
        }
        // 输满一组（且还没输完）就先把冒号带出来，接着输下一组
        if(raw.length()>0&&raw.length()<12&&raw.length()%2==0) b.append(':');
        return b.toString();
    }
    private void zteCalcDialog(){
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(16),dp(8),dp(16),dp(8));
        final EditText macEt=edit(formatMacInput(macHex(prefs.getString("zte_mac",""))),"MAC 地址，如 AA:BB:CC:DD:EE:FF");
        macEt.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        macEt.setSelection(macEt.getText().length());
        // 每输满两位自动加冒号；退格删到冒号时连同前一位一起删，不会卡在冒号上
        macEt.addTextChangedListener(new TextWatcher(){
            private boolean formatting=false;
            private int deleteHexIndex=-1;
            public void beforeTextChanged(CharSequence s,int start,int count,int after){
                deleteHexIndex=-1;
                if(formatting||count!=1||after!=0||start>=s.length()||s.charAt(start)!=':') return;
                int hexBefore=macHex(s.subSequence(0,start).toString()).length();
                // 光标在冒号后=退格，删冒号前一位；光标在冒号前=Delete，删冒号后一位
                deleteHexIndex=(macEt.getSelectionStart()==start+1)?hexBefore-1:hexBefore;
            }
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(Editable e){
                if(formatting) return;
                int cursor=Math.max(0,Math.min(macEt.getSelectionStart(),e.length()));
                int hexCursor=macHex(e.subSequence(0,cursor).toString()).length();
                String raw=macHex(e.toString());
                if(deleteHexIndex>=0&&deleteHexIndex<raw.length()){
                    raw=raw.substring(0,deleteHexIndex)+raw.substring(deleteHexIndex+1);
                    if(deleteHexIndex<hexCursor) hexCursor--;
                }
                deleteHexIndex=-1;
                if(raw.length()>12) raw=raw.substring(0,12);
                if(hexCursor>raw.length()) hexCursor=raw.length();
                String formatted=formatMacInput(raw);
                formatting=true;
                e.replace(0,e.length(),formatted);
                int pos=Math.min(formatted.length(),hexCursor+hexCursor/2);
                macEt.setSelection(pos);
                formatting=false;
            }
        });
        final EditText randEt=edit("","随机码（带C自动选20180207档）");
        final TextView result=tv("",20,true);
        box.addView(macEt); box.addView(randEt); box.addView(result);
        new AlertDialog.Builder(this).setTitle("中兴调试动态密码").setView(box)
            .setPositiveButton("计算",null)
            .setNegativeButton("关闭",null).show()
            .getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){
                    try{
                        String mac=macEt.getText().toString().replace(":",""), rand=randEt.getText().toString().trim();
                        if(mac.trim().length()==0||rand.length()==0){result.setText("MAC 和随机码都要填");return;}
                        prefs.edit().putString("zte_mac",ZteAdbCalc.normalizeMac(mac)).apply();
                        int pwd=ZteAdbCalc.calc(mac,rand);
                        result.setText("动态密码："+pwd+"\n（"+ZteAdbCalc.tier(rand)+" 档，填到盒子选授权时间后打开调试）");
                        append("[中兴调试密码] 已计算，填到盒子动态密码框\n");
                    }catch(Exception e){result.setText("计算失败："+e.getMessage());}
                }});
    }
    private void addWeighted(LinearLayout row,View v){ addWeightedH(row,v,44); }
    private void addWeightedH(LinearLayout row,View v,int h){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(h),1);
        if(row.getChildCount()>0) lp.setMargins(dp(6),0,0,0);
        row.addView(v,lp);
    }
    private LinearLayout.LayoutParams weight(){return new LinearLayout.LayoutParams(0,dp(48),1);}
    private TextView tv(String s,int size,boolean bold){
        TextView t=new TextView(this); t.setText(s); t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,size); t.setTextColor(TEXT);
        if(bold)t.setTypeface(null,android.graphics.Typeface.BOLD);
        t.setPadding(dp(2),dp(2),dp(2),dp(2)); return t;
    }
    private EditText edit(String val,String hint){
        EditText e=new EditText(this); e.setText(val); e.setHint(hint); e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,15);
        e.setTextColor(TEXT); e.setHintTextColor(MUTED); e.setSingleLine(true);
        e.setBackground(rounded(GREY,24));
        e.setPadding(dp(16),dp(10),dp(16),dp(10)); return e;
    }
    private Button btn(String s,View.OnClickListener l){
        Button b=new Button(this); b.setText(s);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,14); b.setTextColor(TEXT);
        b.setAllCaps(false); b.setSingleLine(true); b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setPadding(dp(4),0,dp(4),0); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setOnClickListener(l);
        StateListDrawable st=new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_pressed},rounded(0xFFDCE8FA,24));
        st.addState(new int[]{},rounded(0xFFE3EEFF,24));
        b.setBackground(st);
        return b;
    }
    private void paintTabs(){
        telnetTab.setBackground(rounded(!adbMode?CARD:Color.TRANSPARENT,14));
        telnetTab.setTextColor(!adbMode?BLUE:MUTED);
        adbTab.setBackground(rounded(adbMode?CARD:Color.TRANSPARENT,14));
        adbTab.setTextColor(adbMode?BLUE:MUTED);
    }
    private void setMode(boolean adbM){
        adbMode=adbM; paintTabs();
        portEt.setText(adbMode?prefs.getString("def_adb_port","5555"):prefs.getString("def_telnet_port","23"));
        buildQuickButtons(); updateConnectLabel();
    }
    private void buildQuickButtons(){
        quickRow.removeAllViews();
        String[][] defs = adbMode ? new String[][]{
            {"id","id"},{"型号","getprop ro.product.model"},{"重启调试","stop adbd; start adbd"}
        } : new String[][]{
            {"开调试","setprop service.adb.tcp.port 5555; stop adbd; start adbd"},
            {"查IP","ifconfig"},
            {"开调试2","/system/bin/adbd &"}
        };
        for(int i=0;i<defs.length;i++){
            final int idx=i; final String key=(adbMode?"q_adb_":"q_tel_")+i;
            final String label=defs[i][0];
            final String cmd=prefs.getString(key,defs[i][1]);
            Button b=btn(label,new View.OnClickListener(){public void onClick(View v){
                String c=prefs.getString(key,defs[idx][1]); cmdEt.setText(c); sendCmd(c);}});
            b.setOnLongClickListener(new View.OnLongClickListener(){public boolean onLongClick(View v){
                editQuick(key,label,prefs.getString(key,defs[idx][1])); return true;}});
            addWeightedH(quickRow,b,36);
        }
    }
    private void editQuick(final String key,String label,String cur){
        final EditText e=edit(cur,"");
        new AlertDialog.Builder(this).setTitle("编辑快捷命令："+label).setView(e)
            .setPositiveButton("保存",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    prefs.edit().putString(key,e.getText().toString()).apply();
                    append("[已保存快捷命令]\n");}})
            .setNegativeButton("取消",null).show();
    }
    private boolean isConnected(){
        return adbMode ? (adb!=null&&adb.connected) : (telnet!=null&&telnet.isConnected());
    }
    private void updateConnectLabel(){
        boolean on=isConnected()||(adbMode&&adbWanted);
        connectBtn.setText(connecting?"取消":on?"断开":"连接");
        if(isConnected()){setBg(connectBtn,GREEN);connectBtn.setTextColor(Color.WHITE);}
        else primary(connectBtn);
    }
    private void append(final String s){
        handler.post(new Runnable(){public void run(){
            // cap terminal so log spam / big outputs can't grow it without bound
            if(outputTv.length()>60000)
                outputTv.setText(outputTv.getText().subSequence(outputTv.length()-30000,outputTv.length()));
            outputTv.append(s);
            scroll.post(new Runnable(){public void run(){scroll.fullScroll(View.FOCUS_DOWN);}});
        }});
    }
    private void setStatus(final String s){
        handler.post(new Runnable(){public void run(){
            statusTv.setText(s);
            boolean fail=s.contains("失败")||s.contains("无响应")||s.contains("已断开");
            statusTv.setTextColor(fail?RED:isConnected()?GREEN:MUTED);
            updateConnectLabel();}});
    }
    /** ADB 常连守护 (tick 2s): idle ping every ~10s; on drop, reconnect
        with backoff (2/4/8/15/30s) indefinitely until user disconnects;
        after 3 failed reconnects, if Telnet to the same box is still up,
        re-issue 开ADB over Telnet (throttled 90s) in case adbd died.
        Wake/wifi locks held while wanted so screen-off/doze does not
        kill the socket. */
    private final Runnable adbKeepalive=new Runnable(){public void run(){
        try{ adbSupervisorTick(); }catch(Exception ignored){}
        handler.postDelayed(this,2000);
    }};
    private void adbSupervisorTick(){
        final AdbClient a=adb;
        if(!adbWanted||a==null||keepaliveBusy||connecting) return;
        long now=System.currentTimeMillis();
        if(a.connected){
            if(a.isBusy()||now-a.lastActivityMs()<10000) return;
            keepaliveBusy=true;
            new Thread(new Runnable(){public void run(){
                try{
                    if(!a.ping()&&adbWanted&&adb==a&&!a.connected){
                        adbReconnectFails=0; adbNextRetryMs=0;
                        setStatus("调试通道 断开，自动重连中…（点断开可停）");
                    }
                }finally{ keepaliveBusy=false; }
            }}).start();
            return;
        }
        if(a.isBusy()||now<adbNextRetryMs) return;
        keepaliveBusy=true;
        new Thread(new Runnable(){public void run(){
            try{
                if(a.reconnectIfIdle()&&a.connected){
                    adbReconnectFails=0;
                    if(adbWanted&&adb==a)
                        setStatus("调试通道 已连接 "+a.host()+":"+a.port()+"（常连中）");
                }else if(adbWanted&&adb==a&&!a.connected&&!a.isBusy()){
                    adbReconnectFailed(a,null);
                }
            }catch(Exception e){
                if(adbWanted&&adb==a) adbReconnectFailed(a,e);
            }finally{ keepaliveBusy=false; }
        }}).start();
    }
    private void adbReconnectFailed(AdbClient a,Exception e){
        adbReconnectFails++;
        long[] backoff={2000,4000,8000,15000,30000};
        long wait=backoff[Math.min(adbReconnectFails-1,backoff.length-1)];
        adbNextRetryMs=System.currentTimeMillis()+wait;
        setStatus("调试通道 自动重连中… 第"+adbReconnectFails+"次失败，"+(wait/1000)+"秒后重试（点断开可停）");
        if(adbReconnectFails>=3) telnetKickAdb();
    }
    /** Last resort: adbd itself is down but Telnet to the same box is
        still logged in — restart adbd over Telnet, then supervisor
        reconnects. Throttled so it cannot loop-restart adbd. */
    private void telnetKickAdb(){
        long now=System.currentTimeMillis();
        if(now-lastTelnetKickMs<90000) return;
        if(telnet==null||!telnet.isConnected()||telnetIp==null
                ||adbWantIp==null||!telnetIp.equals(adbWantIp)) return;
        lastTelnetKickMs=now;
        try{
            append("[常连] 调试通道 多次重连失败，经 唤醒通道 重启 调试服务…\n");
            telnet.send("setprop service.adb.tcp.port "+adbWantPort
                +"; stop adbd; start adbd\r\n");
            adbNextRetryMs=now+4000;
        }catch(Exception ignored){}
    }
    private AdbClient newAdbClient() throws Exception{
        AdbClient a=new AdbClient(loadOrCreateKey(),new AdbClient.Listener(){
            public void onLog(String s){append("[调试通道] "+s+"\n");}});
        final AdbClient fa=a;
        a.setStateListener(new AdbClient.StateListener(){
            public void onState(boolean c,String why){
                if(adb!=fa) return;
                if(c) setStatus("调试通道 已连接 "+fa.host()+":"+fa.port()+"（常连中）");
                else if(adbWanted){
                    adbReconnectFails=0; adbNextRetryMs=0;
                    setStatus("调试通道 断开："+why+"，自动重连中…（点断开可停）");
                }else setStatus("调试通道 已断开："+why);
            }});
        return a;
    }
    private void setAdbWanted(String ip,int port){
        adbWanted=true; adbWantIp=ip; adbWantPort=port;
        adbReconnectFails=0; adbNextRetryMs=0;
        acquireAdbLocks();
    }
    private void stopAdbWanted(){
        adbWanted=false; adbWantIp=null;
        releaseAdbLocks();
        if(adb!=null) adb.close();
    }
    private void acquireAdbLocks(){
        try{
            if(adbWakeLock==null){
                PowerManager pm=(PowerManager)getSystemService(POWER_SERVICE);
                adbWakeLock=pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"nettool:adb");
                adbWakeLock.setReferenceCounted(false);
            }
            if(!adbWakeLock.isHeld()) adbWakeLock.acquire();
        }catch(Exception ignored){}
        try{
            if(adbWifiLock==null){
                WifiManager wm=(WifiManager)getApplicationContext()
                    .getSystemService(WIFI_SERVICE);
                int mode=Build.VERSION.SDK_INT>=29
                    ?4:WifiManager.WIFI_MODE_FULL; // 4=WIFI_MODE_FULL_LOW_LATENCY (API29+, jar is 28)
                adbWifiLock=wm.createWifiLock(mode,"nettool:adb");
                adbWifiLock.setReferenceCounted(false);
            }
            if(!adbWifiLock.isHeld()) adbWifiLock.acquire();
        }catch(Exception ignored){}
    }
    private void releaseAdbLocks(){
        try{if(adbWakeLock!=null&&adbWakeLock.isHeld())adbWakeLock.release();}
        catch(Exception ignored){}
        try{if(adbWifiLock!=null&&adbWifiLock.isHeld())adbWifiLock.release();}
        catch(Exception ignored){}
    }
    private void saveHistory(String ip){
        String h=prefs.getString("history","");
        List<String> list=new ArrayList<String>();
        list.add(ip);
        for(String x:h.split("\n")) if(x.length()>0&&!x.equals(ip)&&list.size()<8) list.add(x);
        StringBuilder sb=new StringBuilder();
        for(String x:list){if(sb.length()>0)sb.append("\n");sb.append(x);}
        prefs.edit().putString("history",sb.toString()).putString("ip",ip).apply();
    }
    private List<String> historyList(){
        List<String> list=new ArrayList<String>();
        for(String x:prefs.getString("history","").split("\n"))
            if(x.trim().length()>0&&!list.contains(x.trim())) list.add(x.trim());
        return list;
    }
    private String historyNote(String ip){
        for(String line:prefs.getString("history_notes","").split("\n")){
            int t=line.indexOf('\t');
            if(t>0&&line.substring(0,t).equals(ip)) return line.substring(t+1);
        }
        return "";
    }
    private void refreshNote(){
        if(noteTv==null||ipEt==null) return;
        String note=historyNote(ipEt.getText().toString().trim());
        if(note.length()>0){ noteTv.setText("备注："+note); noteTv.setVisibility(View.VISIBLE); }
        else { noteTv.setText(""); noteTv.setVisibility(View.GONE); }
    }
    private void setHistoryNote(String ip,String note){
        String clean=note.replace("\t"," ").replace("\n"," ").trim();
        StringBuilder sb=new StringBuilder();
        for(String line:prefs.getString("history_notes","").split("\n")){
            int t=line.indexOf('\t');
            if(t>0&&!line.substring(0,t).equals(ip)){
                if(sb.length()>0)sb.append("\n"); sb.append(line);
            }
        }
        if(clean.length()>0){
            if(sb.length()>0)sb.append("\n");
            sb.append(ip).append('\t').append(clean);
        }
        prefs.edit().putString("history_notes",sb.toString()).apply();
    }
    private void removeHistory(String ip){
        StringBuilder sb=new StringBuilder();
        for(String x:historyList()) if(!x.equals(ip)){
            if(sb.length()>0)sb.append("\n"); sb.append(x);
        }
        prefs.edit().putString("history",sb.toString()).apply();
        setHistoryNote(ip,"");
    }
    private void editHistoryNote(final String ip,final Runnable after){
        final EditText e=new EditText(this);
        e.setText(historyNote(ip)); e.setHint("如：客厅创维 / 库房小米盒子 / VIDDA电视");
        e.setSelection(e.getText().length());
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20),dp(8),dp(20),0);
        TextView ipTv=tv(ip,13,false); ipTv.setTextColor(MUTED); box.addView(ipTv);
        box.addView(e);
        new AlertDialog.Builder(this).setTitle("备注设备").setView(box)
        .setPositiveButton("保存",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                if(!historyList().contains(ip)) saveHistory(ip);
                setHistoryNote(ip,e.getText().toString()); refreshNote();
                toast("备注已保存");
                if(after!=null)after.run();
            }})
        .setNeutralButton("清除备注",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                setHistoryNote(ip,""); refreshNote(); if(after!=null)after.run();
            }})
        .setNegativeButton("取消",null).show();
    }
    /** Connection history: pick from a dialog (not blind cycling), each
        entry can carry a device remark so boxes are told apart. */
    private void historyDialog(){
        final LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16),dp(6),dp(16),dp(6));
        TextView hint=tv("点一条填入 IP；点「备注」给设备起名，区分是哪台盒子/电视。",12,false);
        hint.setTextColor(MUTED); hint.setLineSpacing(dp(2),1f); box.addView(hint);
        final LinearLayout listBox=new LinearLayout(this); listBox.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv=new ScrollView(this); sv.addView(listBox);
        box.addView(sv,new LinearLayout.LayoutParams(-1,dp(340)));
        final AlertDialog[] dlg=new AlertDialog[1];
        final Runnable[] render=new Runnable[1];
        render[0]=new Runnable(){public void run(){
            listBox.removeAllViews();
            List<String> list=historyList();
            if(list.isEmpty()){
                TextView empty=tv("还没有历史地址。\n先在连接页填 IP 连接一次，或点下面「当前 IP 加入并备注」。",13,false);
                empty.setTextColor(MUTED); empty.setLineSpacing(dp(3),1f);
                empty.setPadding(0,dp(18),0,dp(18)); listBox.addView(empty);
            }
            for(final String ip:list){
                String note=historyNote(ip);
                LinearLayout row=new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(rounded(GREY,16)); row.setPadding(dp(14),dp(10),dp(8),dp(10));
                row.setClickable(true); row.setFocusable(true);
                LinearLayout tx=new LinearLayout(MainActivity.this); tx.setOrientation(LinearLayout.VERTICAL);
                TextView name=tv(note.length()>0?note:"未备注设备",16,true);
                name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tx.addView(name);
                TextView sub=tv(ip+(ip.equals(ipEt.getText().toString().trim())?" · 当前填写":""),12,false);
                sub.setTextColor(MUTED); tx.addView(sub);
                row.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
                Button noteBtn=btn("备注",new View.OnClickListener(){
                    public void onClick(View v){ editHistoryNote(ip,render[0]); }});
                noteBtn.setTextColor(BLUE); noteBtn.setBackground(rounded(CARD,14));
                row.addView(noteBtn,new LinearLayout.LayoutParams(dp(64),dp(40)));
                Button delBtn=btn("删除",new View.OnClickListener(){
                    public void onClick(View v){
                        removeHistory(ip); toast("已删除 "+ip); render[0].run(); }});
                delBtn.setTextColor(RED); delBtn.setBackground(rounded(CARD,14));
                LinearLayout.LayoutParams dlp=new LinearLayout.LayoutParams(dp(64),dp(40));
                dlp.setMargins(dp(8),0,0,0); row.addView(delBtn,dlp);
                row.setOnClickListener(new View.OnClickListener(){
                    public void onClick(View v){
                        ipEt.setText(ip); saveHistory(ip);
                        String n=historyNote(ip);
                        toast("已填入 "+(n.length()>0?n+" ":"")+ip);
                        append("[历史] 已选择 "+(n.length()>0?n+" ":"")+ip+"\n");
                        if(dlg[0]!=null)dlg[0].dismiss();
                    }});
                listBox.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),8,0));
            }
        }};
        render[0].run();
        dlg[0]=new AlertDialog.Builder(this).setTitle("连接历史").setView(box)
        .setPositiveButton("当前 IP 加入并备注",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                String ip=ipEt.getText().toString().trim();
                if(ip.length()==0||ip.endsWith(".")){toast("先填完整 IP");return;}
                saveHistory(ip); editHistoryNote(ip,null);
            }})
        .setNegativeButton("关闭",null).create();
        dlg[0].show();
    }
    private void toggleConnect(){
        if(connecting){ // cancel in-flight attempt, only that mode's client
            connectGen++; connecting=false;
            if(connectingMode) stopAdbWanted();
            else if(telnet!=null){ telnet.close(); telnetIp=null; }
            setStatus("已取消连接"+(adbWanted?"（调试通道 常连不受影响）":""));
            handler.post(new Runnable(){public void run(){updateConnectLabel();}});
            return;
        }
        if(adbMode&&(isConnected()||adbWanted)){
            stopAdbWanted();
            setStatus("调试通道 已断开（常连已停）");
            handler.post(new Runnable(){public void run(){updateConnectLabel();}});
            return;
        }
        if(!adbMode&&isConnected()){
            if(telnet!=null)telnet.close(); telnetIp=null;
            setStatus("唤醒通道 已断开"+(adbWanted?"（调试通道 常连不受影响）":""));
            handler.post(new Runnable(){public void run(){updateConnectLabel();}});
            return;
        }
        final String ip=ipEt.getText().toString().trim();
        int p; try{p=Integer.parseInt(portEt.getText().toString().trim());}catch(Exception e){p=adbMode?5555:23;}
        final int port=p;
        final boolean mode=adbMode;
        final int gen=++connectGen;
        connecting=true; connectingMode=mode;
        saveHistory(ip);
        if(mode) setAdbWanted(ip,port);
        setStatus("连接中 "+ip+":"+port+" …");
        new Thread(new Runnable(){public void run(){
            try{
                if(mode){
                    if(adb!=null) adb.close();
                    adb=newAdbClient();
                    // keep target on failure: supervisor keeps retrying
                    // (adbd may still be starting after Telnet 开ADB)
                    adb.connect(ip,port,60000,false);
                    if(gen==connectGen) setStatus("调试通道 已连接 "+ip+":"+port+"（常连中）");
                }else{
                    if(telnet!=null) telnet.close();
                    final TelnetClient t=new TelnetClient(new TelnetClient.Listener(){
                        public void onData(String s){append(s);}
                        public void onClosed(String why){
                            if(telnetIp!=null&&telnetIp.equals(ip)) telnetIp=null;
                            if(gen==connectGen) setStatus("唤醒通道 "+why
                                +(adbWanted?"（调试通道 常连不受影响）":""));}});
                    telnet=t;
                    telnet.setStateListener(new TelnetClient.StateListener(){
                        public void onState(String st){
                            if(gen==connectGen)
                                setStatus(st+" "+ip+":"+port+" …");}});
                    telnet.connect(ip,port); // returns only after peer data verified
                    telnetIp=ip;
                    if(gen==connectGen){
                        setStatus("唤醒通道 已连接 "+ip+":"+port+"（登录后点「开调试」自动连 调试通道）");
                        append("\n[唤醒通道 已连接 "+ip+":"+port+"]\n");
                    }
                }
            }catch(Exception e){
                if(gen==connectGen){
                    append("[连接失败] "+e.getMessage()+"\n");
                    if(mode&&adbWanted)
                        setStatus("调试通道 连接失败，自动重连中…（点断开可停）");
                    else setStatus("连接失败: "+e.getMessage());
                }
            }
            if(gen==connectGen) connecting=false;
            handler.post(new Runnable(){public void run(){updateConnectLabel();}});
        }}).start();
    }
    // ---- port probe ----
    private void probeDialog(){
        final String ip=ipEt.getText().toString().trim();
        if(ip.length()==0||ip.endsWith(".")){append("[探测] 先填完整盒子 IP\n");return;}
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12),dp(8),dp(12),dp(8));
        TextView tip=tv("扫 "+ip+" 常见端口，以收到回显为准（代理假通不算）。5555 做 调试通道 握手：已开可连/需授权/非调试通道/未开。点结果填入端口。",12,false);
        tip.setTextColor(MUTED); box.addView(tip);
        final EditText portsEt=new EditText(this);
        portsEt.setText(prefs.getString("probe_ports",PortProbe.DEFAULT_PORTS));
        portsEt.setHint("端口列表，逗号分隔，可改");
        portsEt.setSingleLine(true); portsEt.setTextSize(14);
        box.addView(portsEt);
        final TextView prog=tv("点「开始探测」",12,false); prog.setTextColor(MUTED); box.addView(prog);
        final List<PortProbe.Result> results=Collections.synchronizedList(new ArrayList<PortProbe.Result>());
        final ArrayAdapter<String> adapter=new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,new ArrayList<String>());
        final ListView lv=new ListView(this); lv.setAdapter(adapter);
        box.addView(lv,new LinearLayout.LayoutParams(-1,dp(320)));
        final AlertDialog dlg=new AlertDialog.Builder(this)
            .setTitle("探测端口 "+ip).setView(box)
            .setPositiveButton("开始探测",null)
            .setNegativeButton("关闭",null).create();
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener(){
            public void onItemClick(AdapterView<?> parent,View v,int pos,long id){
                PortProbe.Result r;
                synchronized(results){ if(pos>=results.size())return; r=results.get(pos); }
                boolean adbKind=r.kind==PortProbe.Kind.ADB||r.kind==PortProbe.Kind.ADB_AUTH;
                setMode(adbKind);
                portEt.setText(String.valueOf(r.port));
                append("[探测] 已填 "+ip+":"+r.port+" "+r.label()+(r.banner.length()>0?" 「"+r.banner+"」":"")+"\n");
                dlg.dismiss();
            }});
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                final List<Integer> ports=PortProbe.parsePorts(portsEt.getText().toString());
                if(ports.isEmpty()){prog.setText("端口列表为空，填如 23,3000,5555");return;}
                prefs.edit().putString("probe_ports",portsEt.getText().toString().trim()).apply();
                saveHistory(ip);
                synchronized(results){results.clear();}
                adapter.clear(); adapter.notifyDataSetChanged();
                prog.setText("探测中 "+ip+" 共 "+ports.size()+" 个端口…");
                append("[探测] "+ip+" 端口 "+ports+"\n");
                new Thread(new Runnable(){public void run(){
                    KeyPair key=null;
                    try{key=loadOrCreateKey();}catch(Exception ignored){}
                    final List<PortProbe.Result> all=PortProbe.scan(ip,ports,key,
                        new PortProbe.Listener(){public void onResult(final PortProbe.Result r){
                            handler.post(new Runnable(){public void run(){
                                synchronized(results){results.add(r);}
                                adapter.add(r.line()); adapter.notifyDataSetChanged();
                                prog.setText("探测中… 已回 "+adapter.getCount()+"/"+ports.size());
                            }});}});
                    handler.post(new Runnable(){public void run(){
                        synchronized(results){results.clear();results.addAll(all);}
                        adapter.clear();
                        for(PortProbe.Result r:all) adapter.add(r.line());
                        adapter.notifyDataSetChanged();
                        int tel=0,adbOk=0,adbAuth=0;
                        for(PortProbe.Result r:all){
                            if(r.kind==PortProbe.Kind.TELNET)tel++;
                            if(r.kind==PortProbe.Kind.ADB)adbOk++;
                            if(r.kind==PortProbe.Kind.ADB_AUTH)adbAuth++;
                        }
                        prog.setText("完成：唤醒通道 "+tel+" 个，调试通道可连 "+adbOk+" 个，调试通道需授权 "+adbAuth+" 个。点一行填入。");
                        for(PortProbe.Result r:all) append("[探测] "+r.line()+"\n");
                    }});
                }}).start();
            }});
    }
    private void sendCmd(final String cmd){
        if(cmd==null||cmd.trim().length()==0) return;
        append("\n$ "+cmd+"\n");
        final boolean restartsAdbd=cmd.contains("start adbd")||cmd.contains("adbd &");
        new Thread(new Runnable(){public void run(){
            try{
                if(adbMode){
                    if(adb==null){append("[调试通道 未连接] 先点连接\n");return;}
                    append(adb.exec(cmd)); // dead link: auto-reconnect once + resend inside
                }else{
                    if(telnet==null||!telnet.isConnected()){append("[唤醒通道 未连接]\n");return;}
                    telnet.send(cmd+"\r\n");
                    if(restartsAdbd) onAdbdStartedViaTelnet(cmd);
                }
            }catch(Exception e){
                append("[发送失败] "+e+"\n");
                if(adbMode&&adb!=null&&!adb.connected)
                    setStatus("调试通道 已断开：发送失败 "+e.getMessage());
            }
        }}).start();
    }
    /** 开ADB/重启adbd sent over Telnet: adbd restart kills any existing
        ADB socket, so drop it proactively and let the supervisor
        reconnect to the new adbd. If ADB was never connected, start
        wanting it now (same IP, port from setprop or default) so the
        Telnet→ADB flow needs no extra tap. */
    private void onAdbdStartedViaTelnet(String cmd) throws Exception{
        int port=5555;
        java.util.regex.Matcher m=java.util.regex.Pattern
            .compile("service\\.adb\\.tcp\\.port\\s+(\\d+)").matcher(cmd);
        if(m.find()){ try{port=Integer.parseInt(m.group(1));}catch(Exception ignored){} }
        else{ try{port=Integer.parseInt(prefs.getString("def_adb_port","5555"));}
            catch(Exception ignored){} }
        final String ip=telnetIp!=null?telnetIp:ipEt.getText().toString().trim();
        if(ip.length()==0) return;
        if(adb==null) adb=newAdbClient();
        boolean wasWanted=adbWanted;
        setAdbWanted(ip,port);
        adbNextRetryMs=System.currentTimeMillis()+2500; // let adbd come up
        if(adb.connected) adb.forceDead("调试服务重启");
        append("[常连] "+(wasWanted?"调试服务重启，调试通道 将自动重连":"已自动连 调试通道 并保持常连")
            +" "+ip+":"+port+"\n");
        final int fport=port;
        handler.post(new Runnable(){public void run(){
            if(!adbMode) setMode(true); else updateConnectLabel();
            setStatus("调试通道 自动连接中 "+ip+":"+fport+"…（常连，点断开可停）");
        }});
    }
    // ---- scripts ----
    private void loadScripts(){
        if(!prefs.contains("scripts")){
            scripts=ScriptStore.defaults(); saveScripts();
        }else scripts=ScriptStore.deserialize(prefs.getString("scripts",""));
        if(!scripts.isEmpty()) selectedScript=0;
    }
    private void saveScripts(){
        prefs.edit().putString("scripts",ScriptStore.serialize(scripts)).apply();
    }
    private void buildScriptButtons(){
        if(scriptRow==null) return;
        scriptRow.removeAllViews();
        for(int i=0;i<scripts.size();i++){
            final int idx=i;
            Button b=btn(scripts.get(i).name,new View.OnClickListener(){
                public void onClick(View v){selectedScript=idx; buildScriptButtons();}});
            b.setOnLongClickListener(new View.OnLongClickListener(){
                public boolean onLongClick(View v){selectedScript=idx; buildScriptButtons(); runSelectedScript(); return true;}});
            if(i==selectedScript){b.setTag("sel"); primary(b);}
            b.setMaxWidth(dp(150)); LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(34));
            lp.setMargins(0,0,dp(6),0); scriptRow.addView(b,lp);
        }
        if(scripts.isEmpty()){
            TextView t=tv("（暂无脚本，点「新建」或「导入」）",13,false); scriptRow.addView(t);
        }
        scriptSelTv.setText(selectedScript>=0&&selectedScript<scripts.size()
            ? "脚本：已选「"+scripts.get(selectedScript).name+"」（长按直接执行）"
            : "脚本（点选后执行）");
    }
    private void editScript(final int idx,String name,String content){
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12),dp(8),dp(12),dp(8));
        final EditText nameEt=new EditText(this); nameEt.setText(name); nameEt.setHint("脚本名称");
        nameEt.setSingleLine(true); nameEt.setTextSize(16);
        final EditText bodyEt=new EditText(this); bodyEt.setText(content);
        bodyEt.setHint("脚本内容，每行一条命令"); bodyEt.setTextSize(14);
        bodyEt.setGravity(Gravity.TOP); bodyEt.setMinHeight(dp(180));
        bodyEt.setTypeface(android.graphics.Typeface.MONOSPACE);
        box.addView(nameEt); box.addView(bodyEt);
        ScrollView sv=new ScrollView(this); sv.addView(box);
        new AlertDialog.Builder(this)
            .setTitle(idx>=0?"编辑脚本":"新建脚本").setView(sv)
            .setPositiveButton("保存",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    String n=nameEt.getText().toString().trim();
                    if(n.length()==0) n="未命名脚本";
                    ScriptStore.Script sc=new ScriptStore.Script(n,bodyEt.getText().toString());
                    if(idx>=0&&idx<scripts.size()){scripts.set(idx,sc); selectedScript=idx;}
                    else{scripts.add(sc); selectedScript=scripts.size()-1;}
                    saveScripts(); buildScriptButtons();
                    append("[脚本已保存："+n+"]\n");
                }})
            .setNegativeButton("取消",null).show();
    }
    private void deleteSelectedScript(){
        if(selectedScript<0||selectedScript>=scripts.size()){append("[先点选一条脚本]\n");return;}
        final int idx=selectedScript;
        new AlertDialog.Builder(this).setTitle("删除脚本")
            .setMessage("删除「"+scripts.get(idx).name+"」？")
            .setPositiveButton("删除",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    String n=scripts.get(idx).name; scripts.remove(idx);
                    selectedScript=scripts.isEmpty()?-1:Math.min(idx,scripts.size()-1);
                    saveScripts(); buildScriptButtons();
                    append("[脚本已删除："+n+"]\n");}})
            .setNegativeButton("取消",null).show();
    }
    private void runSelectedScript(){
        if(selectedScript<0||selectedScript>=scripts.size()){append("[先点选一条脚本]\n");return;}
        final ScriptStore.Script sc=scripts.get(selectedScript);
        final boolean useAdb=adbMode?(adb!=null&&adb.connected):!(telnet!=null&&telnet.isConnected())&&(adb!=null&&adb.connected);
        final boolean useTelnet=!useAdb&&(telnet!=null&&telnet.isConnected());
        if(!useAdb&&!useTelnet){
            append("[未连接] 先连 唤醒通道 或 调试通道 再执行脚本「"+sc.name+"」\n");
            setStatus("未连接，先连接再执行脚本"); return;
        }
        append("\n[执行脚本："+sc.name+" via "+(useAdb?"调试通道":"唤醒通道")+"]\n");
        new Thread(new Runnable(){public void run(){
            try{
                if(useAdb){
                    append(adb.exec(ScriptStore.adbCommand(sc.content)));
                    append("[脚本完成："+sc.name+"]\n");
                }else{
                    List<String> lines=ScriptStore.telnetLines(sc.content);
                    for(String line:lines){
                        append("$ "+line+"\n");
                        telnet.send(line+"\r\n");
                        Thread.sleep(300);
                    }
                    append("[脚本已逐行发送："+sc.name+"，共 "+lines.size()+" 行]\n");
                }
            }catch(Exception e){append("[脚本执行失败] "+e+"\n");}
        }}).start();
    }
    private void pickScript(){
        Intent i=new Intent(Intent.ACTION_GET_CONTENT); i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try{startActivityForResult(i,43);}catch(Exception e){append("[无文件选择器] "+e+"\n");}
    }
    private String displayName(Uri uri){
        Cursor c=null;
        try{
            c=getContentResolver().query(uri,null,null,null,null);
            if(c!=null&&c.moveToFirst()){
                int k=c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if(k>=0&&c.getString(k)!=null) return c.getString(k);
            }
        }catch(Exception ignored){} finally{if(c!=null)c.close();}
        String seg=uri.getLastPathSegment();
        return seg==null?"script.sh":seg;
    }
    private void importScript(final Uri uri){
        new Thread(new Runnable(){public void run(){
            try{
                InputStream in=getContentResolver().openInputStream(uri);
                ByteArrayOutputStream o=new ByteArrayOutputStream(); byte[] buf=new byte[8192]; int r;
                while((r=in.read(buf))>0){o.write(buf,0,r); if(o.size()>512*1024) throw new IOException("文件超过 512KB");}
                in.close();
                final String text=new String(o.toByteArray(),"UTF-8");
                final String name=ScriptStore.nameFromFile(displayName(uri));
                handler.post(new Runnable(){public void run(){
                    if(isFinishing()||isDestroyed())return;
                    append("[已导入文件，确认后保存为脚本]\n");
                    editScript(-1,name,text);}});
            }catch(Exception e){append("[导入失败] "+e+"\n");}
        }}).start();
    }
    private ScriptStore.Script selectedOrHint(){
        if(selectedScript<0||selectedScript>=scripts.size()){append("[先点选一条脚本]\n");return null;}
        return scripts.get(selectedScript);
    }
    private void exportSelectedScript(){
        ScriptStore.Script sc=selectedOrHint(); if(sc==null)return;
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TITLE,ScriptStore.fileName(sc.name));
        try{startActivityForResult(i,44);}catch(Exception e){append("[无文件选择器] "+e+"\n");}
    }
    private void shareSelectedScript(){
        ScriptStore.Script sc=selectedOrHint(); if(sc==null)return;
        try{
            File dir=new File(getCacheDir(),"scripts"); dir.mkdirs();
            String fn=ScriptStore.fileName(sc.name);
            File f=new File(dir,fn);
            FileOutputStream o=new FileOutputStream(f);
            o.write(sc.content.getBytes("UTF-8")); o.close();
            Uri uri=Uri.parse("content://"+ScriptProvider.AUTHORITY+"/"+Uri.encode(fn));
            Intent i=new Intent(Intent.ACTION_SEND); i.setType("text/plain");
            i.putExtra(Intent.EXTRA_STREAM,uri);
            i.putExtra(Intent.EXTRA_SUBJECT,sc.name);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i,"分享脚本"));
        }catch(Exception e){append("[分享失败] "+e+"\n");}
    }
    private boolean adbReadyForInstall(){
        boolean adbOk=adb!=null&&(adb.connected||adb.host()!=null);
        boolean telOk=telnet!=null&&telnet.isConnected();
        if(!adbOk&&!telOk){
            append("[提示] 先连盒子 调试通道（默认5555）或 唤醒通道，再装 APK\n");
            new AlertDialog.Builder(this).setTitle("还没有连接电视")
                .setMessage("装 APK 要先连上盒子 调试通道（默认 5555）或 唤醒通道。")
                .setPositiveButton("去连接",new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface d,int w){showPage(1);}})
                .setNegativeButton("取消",null).show();
            return false;
        }
        return true;
    }
    private void installApkMenu(){
        // NOTE: setMessage()+setItems() together hides the items on
        // Android (only the message shows, no buttons) - status goes
        // in the title instead.
        new AlertDialog.Builder(this).setTitle("装 APK 到盒子\n"+connStatusText())
        .setItems(new String[]{"选文件（推荐）","输入手机本地路径","输入盒子已有路径"},
        new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,int w){
            if(w==0)pickApk(); else pathInstallDialog(w==2);}}).show();
    }
    private void pickApk(){
        // Picking/viewing a file needs no connection; install is gated
        // in onActivityResult once a file is actually chosen.
        Intent i=new Intent(Intent.ACTION_GET_CONTENT); i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try{startActivityForResult(i,42);}catch(Exception e){append("[无文件选择器] "+e+"\n");}
    }
    private void pathInstallDialog(final boolean remote){
        final String key=remote?"apk_remote_hist":"apk_local_hist";
        String hist=prefs.getString(key,"");
        String last=hist.length()>0?hist.split("\n")[0]:(remote?"/data/local/tmp/":"/sdcard/Download/");
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12),dp(8),dp(12),dp(8));
        TextView tip=tv(remote?"盒子上已有的 APK 路径，直接 pm install -r"
            :"手机本地 APK 路径，读取后推送到盒子并自动安装。Android 11+ 分区存储可能读不到，失败请改用「选文件」",12,false);
        tip.setTextColor(MUTED); box.addView(tip);
        final EditText pathEt=new EditText(this); pathEt.setText(last);
        pathEt.setHint(remote?"/data/local/tmp/xxx.apk":"/sdcard/Download/xxx.apk");
        pathEt.setSingleLine(true); pathEt.setTextSize(15);
        pathEt.setSelection(pathEt.getText().length());
        box.addView(pathEt);
        LinearLayout shortcuts=new LinearLayout(this); shortcuts.setOrientation(LinearLayout.HORIZONTAL);
        String[] dirs=remote?new String[]{"/data/local/tmp/","/sdcard/Download/","/sdcard/"}
                            :new String[]{"/sdcard/Download/","/sdcard/","/storage/emulated/0/Download/"};
        for(final String dir:dirs){
            Button b=btn(dir.replace("/storage/emulated/0/","内部/"),new View.OnClickListener(){
                public void onClick(View v){pathEt.setText(dir);pathEt.setSelection(dir.length());}});
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,11);
            addWeighted(shortcuts,b);
        }
        Button histBtn=btn("历史",new View.OnClickListener(){public void onClick(View v){
            final String h=prefs.getString(key,"");
            if(h.length()==0){append("[无路径历史]\n");return;}
            final String[] arr=h.split("\n");
            new AlertDialog.Builder(MainActivity.this).setTitle("路径历史")
            .setItems(arr,new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    pathEt.setText(arr[w]);pathEt.setSelection(arr[w].length());}}).show();
        }});
        histBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,11);
        addWeighted(shortcuts,histBtn);
        box.addView(shortcuts);
        new AlertDialog.Builder(this).setTitle(remote?"盒子路径安装":"手机路径安装")
        .setView(box)
        .setPositiveButton("安装",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                if(!adbReadyForInstall())return;
                String path=ApkInstall.normalize(pathEt.getText().toString(),remote);
                String err=ApkInstall.validate(path);
                if(err!=null){append("[路径不合法] "+err+"："+path+"\n");return;}
                prefs.edit().putString(key,ApkInstall.joinHistory(
                    ApkInstall.addHistory(prefs.getString(key,""),path,8))).apply();
                if(remote)installRemotePath(path); else installLocalPath(path);
            }})
        .setNegativeButton("取消",null).show();
    }
    private void installRemotePath(final String path){
        if(!adbReadyForInstall())return;
        append("[盒子路径安装] "+path+"\n");
        new Thread(new Runnable(){public void run(){
            try{
                if(adb==null||!(adb.connected||adb.host()!=null)){
                    if(telnet!=null&&telnet.isConnected()){
                        telnet.send(ApkInstall.pmInstallCommand(path)+"\r\n");
                        append("[已经 唤醒通道 发出安装命令，看终端输出 Success/Failure]\n");
                        return;
                    }
                    append("[装APK失败] 调试通道/唤醒通道 都未连接\n"); return;
                }
                String out=adb.exec(ApkInstall.pmInstallCommand(path));
                append(out);
                append(ApkInstall.installSucceeded(out)?"[安装成功] "+path+"\n"
                    :"[安装未成功] 看上面 pm 输出；路径不存在或签名冲突都会失败\n");
            }catch(Exception e){append("[装APK失败] "+e+"\n");}
        }}).start();
    }
    private void installLocalPath(final String path){
        if(!adbReadyForInstall())return;
        // Android 10 and below: direct /sdcard read needs runtime storage permission.
        if(Build.VERSION.SDK_INT<33 && checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                !=android.content.pm.PackageManager.PERMISSION_GRANTED){
            append("[需要存储权限] 已请求授权，允许后重新点装APK填路径；或直接用「选文件」免权限\n");
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE},51);
            return;
        }
        append("[手机路径安装] "+path+"\n");
        new Thread(new Runnable(){public void run(){
            try{
                File f=new File(path);
                if(!f.exists()||!f.isFile()){
                    append("[读不到文件] "+path+" 不存在。Android 11+ 分区存储下路径直读常被拦，请改用「装APK→选文件」\n");return;
                }
                if(!f.canRead()){
                    append("[读不到文件] "+path+" 无读取权限（分区存储限制），请改用「装APK→选文件」\n");return;
                }
                InputStream in=new FileInputStream(f);
                installFromStream(in,path,f.length());
            }catch(SecurityException e){
                append("[读不到文件] "+e+"。分区存储限制，请改用「装APK→选文件」\n");
            }catch(Exception e){append("[装APK失败] "+e+"；路径读不到时改用选文件\n");}
        }}).start();
    }
    /**
     * Install APK: HTTP pull first (phone serves, box wget — old adbd sync/shell
     * push breaks too easily), fall back to ADB sync push. Works via ADB shell
     * or Telnet shell, whichever is connected.
     */
    private boolean installFromStream(InputStream in,String label,long size) throws Exception{
        String remote=ApkInstall.remoteTmpPath(label);
        byte[] data;
        try{
            ByteArrayOutputStream bos=new ByteArrayOutputStream(size>0?(int)Math.min(size,1<<26):1<<20);
            byte[] buf=new byte[65536]; int r;
            while((r=in.read(buf))>0){
                bos.write(buf,0,r);
                if(bos.size()>256L*1024*1024) throw new IOException("APK 太大（>256MB）");
            }
            data=bos.toByteArray();
        }finally{ try{in.close();}catch(Exception ignored){} }
        append("[上传] "+label+" ("+(data.length/1024)+"KB) -> "+remote+"\n");
        boolean delivered=false;
        // 1) HTTP pull
        HttpPush http=new HttpPush(data,ApkInstall.fileName(remote),new HttpPush.Listener(){
            public void onProgress(int pct,long sent,long total){
                append("[http] 发送 "+pct+"% ("+(sent/1024)+"/"+(total/1024)+"KB)\n");}
            public void onLog(String s){ append(s+"\n"); }});
        try{
            String url=http.start();
            if(url==null){
                append("[http] 找不到手机局域网 IP，跳过 HTTP 推送\n");
            }else{
                String cmd=HttpPush.downloadCommand(url,remote);
                String dlOut="";
                if(adb!=null&&(adb.connected||adb.host()!=null)){
                    try{ dlOut=adb.exec(cmd); append(dlOut); }
                    catch(Exception e){
                        append("[http] 调试通道 下载命令异常: "+e.getMessage()+"（看文件是否已下完）\n");
                    }
                    String ls="";
                    try{ ls=adb.exec("ls -l "+ApkInstall.shellQuote(remote)+" 2>&1"); }catch(Exception ignored){}
                    delivered=HttpPush.downloadOk(dlOut,data.length,ls)
                        && http.awaitServed(3000);
                    if(!delivered) append("[http] 下载未确认完成 ls="+ls.trim()+"\n");
                }else if(telnet!=null&&telnet.isConnected()){
                    append("[http] 经 唤醒通道 让盒子下载…\n");
                    telnet.send(cmd+"\r\n");
                    delivered=http.awaitServed(120000);
                    if(delivered) Thread.sleep(1000); // let wget flush/close file
                }
            }
        }catch(Exception e){
            append("[http] 推送失败: "+e.getMessage()+"\n");
        }finally{ http.stop(); }
        // 2) ADB sync/shell push fallback
        if(!delivered){
            if(adb==null||adb.host()==null)
                throw new IOException("HTTP 推送未成功且 调试通道 未连接，无法回退 sync 推送");
            append("[上传] HTTP 未成功，回退 调试文件传输 推送…\n");
            adb.push(new ByteArrayInputStream(data),remote,data.length);
        }
        // 3) pm install
        append("[安装中] pm install -r "+remote+"\n");
        if(adb!=null&&(adb.connected||adb.host()!=null)){
            String out=adb.exec(ApkInstall.pmInstallCommand(remote));
            append(out);
            boolean ok=ApkInstall.installSucceeded(out);
            append(ok?"[安装成功] "+ApkInstall.fileName(label)+"\n"
                :"[安装未成功] 看上面 pm 输出（签名冲突/版本降级/空间不足等）\n");
            return ok;
        }else if(telnet!=null&&telnet.isConnected()){
            telnet.send(ApkInstall.pmInstallCommand(remote)+"\r\n");
            append("[已经 唤醒通道 发出安装命令，看终端输出 Success/Failure]\n");
            return false; // result unknown via Telnet: don't chain set-home/guard
        }else throw new IOException("文件已送达但 调试通道/唤醒通道 都断了，手动 pm install -r "+remote);
    }
    private long querySize(Uri uri){
        Cursor c=null;
        try{
            c=getContentResolver().query(uri,null,null,null,null);
            if(c!=null&&c.moveToFirst()){
                int k=c.getColumnIndex(OpenableColumns.SIZE);
                if(k>=0&&!c.isNull(k)) return c.getLong(k);
            }
        }catch(Exception ignored){} finally{if(c!=null)c.close();}
        return -1;
    }
    @Override protected void onActivityResult(int req,int res,Intent data){
        super.onActivityResult(req,res,data);
        if(req==43&&res==RESULT_OK&&data!=null&&data.getData()!=null){
            importScript(data.getData()); return;
        }
        if(req==44&&res==RESULT_OK&&data!=null&&data.getData()!=null){
            final ScriptStore.Script sc=selectedOrHint(); if(sc==null)return;
            final Uri dest=data.getData();
            new Thread(new Runnable(){public void run(){
                try{
                    OutputStream o=getContentResolver().openOutputStream(dest);
                    o.write(sc.content.getBytes("UTF-8")); o.close();
                    append("[脚本已导出："+ScriptStore.fileName(sc.name)+"]\n");
                }catch(Exception e){append("[导出失败] "+e+"\n");}
            }}).start();
            return;
        }
        if(req==45&&res==RESULT_OK&&data!=null&&data.getData()!=null){ pushPickedFile(data.getData()); return; }
        if(req==46&&res==RESULT_OK&&data!=null&&data.getData()!=null){
            final Uri dest=data.getData(); final byte[] bytes=pendingPull; pendingPull=null;
            new Thread(new Runnable(){public void run(){
                try{ OutputStream o=getContentResolver().openOutputStream(dest);
                    o.write(bytes); o.close(); append("[已保存] "+pendingPullName+" ("+(bytes.length/1024)+"KB)\n");
                }catch(Exception e){append("[保存失败] "+e+"\n");}}}).start();
            return; }
        if(req==42&&res==RESULT_OK&&data!=null&&data.getData()!=null){
            if(!adbReadyForInstall())return;
            pickedApk=data.getData();
            final String name=displayName(pickedApk);
            final long size=querySize(pickedApk);
            append("[已选文件，上传并安装…] "+name+"\n");
            new Thread(new Runnable(){public void run(){
                try{
                    InputStream in=getContentResolver().openInputStream(pickedApk);
                    installFromStream(in,name,size);
                }catch(Exception e){append("[装APK失败] "+e+"\n");}
            }}).start();
        }
    }
    private KeyPair loadOrCreateKey() throws Exception{
        File priv=new File(getFilesDir(),"adbkey"), pub=new File(getFilesDir(),"adbkey.pub");
        KeyFactory kf=KeyFactory.getInstance("RSA");
        if(priv.exists()&&pub.exists()){
            byte[] pb=readFile(priv), ub=readFile(pub);
            return new KeyPair(kf.generatePublic(new X509EncodedKeySpec(ub)),
                               kf.generatePrivate(new PKCS8EncodedKeySpec(pb)));
        }
        KeyPairGenerator g=KeyPairGenerator.getInstance("RSA"); g.initialize(2048);
        KeyPair kp=g.generateKeyPair();
        writeFile(priv,kp.getPrivate().getEncoded());
        writeFile(pub,kp.getPublic().getEncoded());
        append("[已生成本机 调试通道 密钥，首次连盒子请在盒子屏幕确认授权]\n");
        return kp;
    }
    private byte[] readFile(File f) throws Exception{
        FileInputStream in=new FileInputStream(f); ByteArrayOutputStream o=new ByteArrayOutputStream();
        byte[] buf=new byte[4096];int r;while((r=in.read(buf))>0)o.write(buf,0,r);in.close();return o.toByteArray();
    }
    private void writeFile(File f,byte[] b) throws Exception{
        FileOutputStream o=new FileOutputStream(f);o.write(b);o.close();
    }
    // ---- online update (GitHub Releases update.json) ----
    private volatile boolean updateBusy=false;
    private void updateDialog(){
        final boolean auto=prefs.getBoolean("auto_update",true);
        new AlertDialog.Builder(this).setTitle("在线更新（当前 v"+appVersion()+"）")
            .setItems(new String[]{"检查更新",auto?"关闭自动检查（当前：开）":"打开自动检查（当前：关）"},
            new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,int w){
                if(w==0) checkUpdate(true);
                else{
                    prefs.edit().putBoolean("auto_update",!auto).apply();
                    if(setAutoUpdateSub!=null) setAutoUpdateSub.setText(!auto?"开":"关");
                    toast("自动检查更新已"+(!auto?"打开":"关闭"));
                    append("[更新] 自动检查已"+(!auto?"打开，启动时检查":"关闭，点右上角版本号手动检查")+"\n");
                }}}).show();
    }
    private void checkUpdate(final boolean manual){
        if(updateBusy){
            if(manual){ append("[更新] 正在检查/下载中…\n"); toast("正在检查更新…"); }
            return; }
        updateBusy=true;
        if(manual){ append("[更新] 检查中…\n"); toast("正在检查更新…"); }
        new Thread(new Runnable(){public void run(){
            try{
                final Updater.Info info=Updater.fetch(Updater.UPDATE_URL);
                if(Updater.isNewer(info,appVersionCode())){
                    handler.post(new Runnable(){public void run(){
                        if(isFinishing()||isDestroyed()){updateBusy=false;return;}
                        new AlertDialog.Builder(MainActivity.this)
                            .setTitle("有新版本 v"+info.versionName)
                            .setMessage("当前 v"+appVersion()+"，新版 v"+info.versionName+"。"+(info.changelog.length()>0?"\n\n更新说明：\n"+info.changelog:"")+"\n\n下载后校验再安装？")
                            .setPositiveButton("下载安装",new DialogInterface.OnClickListener(){
                                public void onClick(DialogInterface d,int w){downloadUpdate(info);}})
                            .setNegativeButton("稍后",new DialogInterface.OnClickListener(){
                                public void onClick(DialogInterface d,int w){updateBusy=false;}})
                            .setOnCancelListener(new DialogInterface.OnCancelListener(){
                                public void onCancel(DialogInterface d){updateBusy=false;}})
                            .show();}});
                }else{
                    // 同版（含本地 2.8 与 GitHub 2.8 同版、本地功能更新但未发版）
                    // 一律已是最新，不误报有更新。手动检查必须在当前页看得见结果，
                    // 不能只写连接页终端（在设置页点检查会像没反应）。
                    updateBusy=false;
                    append("[更新] 已是最新 v"+appVersion()+"\n");
                    if(manual) handler.post(new Runnable(){public void run(){
                        if(isFinishing()||isDestroyed())return;
                        toast("已是最新 v"+appVersion());
                        new AlertDialog.Builder(MainActivity.this)
                            .setTitle("已是最新")
                            .setMessage("当前 v"+appVersion()+"，线上最新 v"
                                +(info.versionName.length()>0?info.versionName:appVersion())
                                +"，不用更新。")
                            .setPositiveButton("知道了",null).show();}});
                }
            }catch(final Exception e){
                updateBusy=false;
                append("[更新] 检查失败: "+e.getMessage()+"（网络/代理问题可稍后手动重试）\n");
                if(manual) handler.post(new Runnable(){public void run(){
                    if(isFinishing()||isDestroyed())return;
                    new AlertDialog.Builder(MainActivity.this)
                        .setTitle("检查更新失败")
                        .setMessage("没连上更新服务器，当前 v"+appVersion()
                            +" 可继续用。\n\n"+e.getMessage()
                            +"\n\n网络/代理问题可稍后在设置里重新点「检查更新」。")
                        .setPositiveButton("知道了",null).show();}});
            }
        }}).start();
    }
    private void downloadUpdate(final Updater.Info info){
        append("[更新] 下载 v"+info.versionName+" …\n");
        new Thread(new Runnable(){public void run(){
            try{
                File dir=new File(getCacheDir(),"update"); dir.mkdirs();
                final File apk=new File(dir,"NetTool-"+info.versionName+".apk");
                String sha=Updater.download(info.apkUrl,apk,new Updater.Progress(){
                    public void onProgress(int pct,long done,long total){
                        append("[更新] 下载 "+pct+"% ("+(done/1024)+"/"+(total/1024)+"KB)\n");}});
                if(!sha.equals(info.sha256))
                    throw new IOException("sha256 校验不通过，已中止安装");
                append("[更新] sha256 校验通过\n");
                verifyApk(apk);
                handler.post(new Runnable(){public void run(){launchInstall(apk);}});
            }catch(Exception e){
                append("[更新] 下载/校验失败: "+e.getMessage()+"\n");
            }finally{ updateBusy=false; }
        }}).start();
    }
    /** Package name + signing certificate must match the installed app. */
    private void verifyApk(File apk) throws Exception{
        android.content.pm.PackageManager pm=getPackageManager();
        int flags=Build.VERSION.SDK_INT>=28
            ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
            : android.content.pm.PackageManager.GET_SIGNATURES;
        android.content.pm.PackageInfo pi=pm.getPackageArchiveInfo(apk.getAbsolutePath(),flags);
        if(pi==null) throw new IOException("APK 解析失败");
        if(!getPackageName().equals(pi.packageName))
            throw new IOException("包名不对: "+pi.packageName);
        String mine=signDigest(pm.getPackageInfo(getPackageName(),flags));
        String theirs=signDigest(pi);
        if(mine.length()==0||!mine.equals(theirs))
            throw new IOException("签名与当前版本不一致，已中止安装");
        append("[更新] 包名+签名校验通过\n");
    }
    private String signDigest(android.content.pm.PackageInfo pi){
        try{
            byte[] cert=null;
            if(Build.VERSION.SDK_INT>=28&&pi.signingInfo!=null){
                android.content.pm.Signature[] s=pi.signingInfo.getApkContentsSigners();
                if(s!=null&&s.length>0) cert=s[0].toByteArray();
            }else if(pi.signatures!=null&&pi.signatures.length>0){
                cert=pi.signatures[0].toByteArray();
            }
            return cert==null?"":Updater.sha256Hex(cert);
        }catch(Exception e){return "";}
    }
    private void launchInstall(File apk){
        if(Build.VERSION.SDK_INT>=26&&!getPackageManager().canRequestPackageInstalls()){
            append("[更新] 需要允许 盒子管家 安装未知应用，跳设置打开后重新点右上角版本号\n");
            try{
                Intent i=new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:"+getPackageName()));
                startActivity(i);
            }catch(Exception e){append("[更新] 打开设置失败: "+e+"\n");}
            return;
        }
        Uri uri=Uri.parse("content://"+ScriptProvider.AUTHORITY+"/"+Uri.encode(apk.getName()));
        Intent i=new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri,"application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_ACTIVITY_NEW_TASK);
        try{ startActivity(i); append("[更新] 已拉起安装器，点安装覆盖升级\n"); }
        catch(Exception e){ append("[更新] 拉起安装器失败: "+e+"\n"); }
    }
    // ---- pages / liquid nav ----
    private void replacePage(int idx,View nv){
        // Rebuilt pages MUST be swapped into the root; merely assigning
        // pages[idx] left the old (visible) page on top covering every
        // other page, so home cards / quick rows stopped receiving taps.
        if(rootLayout!=null){
            int pos=pages[idx]!=null?rootLayout.indexOfChild(pages[idx]):-1;
            if(pages[idx]!=null) rootLayout.removeView(pages[idx]);
            nv.setVisibility(View.GONE);
            if(pos>=0) rootLayout.addView(nv,pos,new FrameLayout.LayoutParams(-1,-1));
            else rootLayout.addView(nv,Math.max(0,rootLayout.getChildCount()-1),
                new FrameLayout.LayoutParams(-1,-1));
        }
        pages[idx]=nv;
    }
    private void toast(String m){
        handler.post(new Runnable(){public void run(){
            Toast.makeText(MainActivity.this,m,Toast.LENGTH_SHORT).show();}});
    }
    private void showPage(int idx){
        if(subView!=null) closeAllSub();
        // 系统日志等非底栏页是三级页：记住从哪个主页面进来的，返回回那里，
        // 不能让系统返回键直接退出软件
        if(idx>=4&&curPage>=0&&curPage<4) pageReturn=curPage;
        curPage=idx;
        // 非底栏页（系统日志）按三级页对待：隐藏底栏，和二级页一致
        if(navView!=null) navView.setVisibility(idx>=4?View.GONE:View.VISIBLE);
        for(int i=0;i<pages.length;i++)
            if(pages[i]!=null) pages[i].setVisibility(i==idx?View.VISIBLE:View.GONE);
        if(pages[idx]!=null&&rootLayout!=null){
            // keep current page above hidden siblings but below bottom nav
            rootLayout.bringChildToFront(pages[idx]);
            if(rootLayout.getChildCount()>0)
                rootLayout.bringChildToFront(rootLayout.getChildAt(rootLayout.getChildCount()-1)==pages[idx]
                    ?rootLayout.getChildAt(rootLayout.getChildCount()-2)
                    :rootLayout.getChildAt(rootLayout.getChildCount()-1));
        }
        for(int i=0;i<4;i++){
            if(navBtns[i]!=null){
                navBtns[i].setBackground(rounded(i==idx?(darkMode?0xFF24344D:0xFFE3EEFF):Color.TRANSPARENT,22));
                if(navLabels[i]!=null) navLabels[i].setTextColor(i==idx?BLUE:MUTED);
                if(navIcons[i]!=null) navIcons[i].setColors(Color.TRANSPARENT,i==idx?BLUE:MUTED);
            }
        }
        if(idx==2&&appPkgs.isEmpty()) loadApps();
        if(deviceStatusTv!=null) deviceStatusTv.setText(statusTv==null?"未连接":statusTv.getText());
    }
    // 左右滑动切换主页面：底栏上轻滑即可，页面上需大滑动；终端/输入框/横滚区不触发
    private float swipeX, swipeY; private boolean swipeTrack, swipeFired, swipeOnNav, swipeSkip;
    private boolean rawIn(View v,float x,float y){
        if(v==null||v.getVisibility()!=View.VISIBLE) return false;
        int[] loc=new int[2]; v.getLocationOnScreen(loc);
        return x>=loc[0]&&x<loc[0]+v.getWidth()&&y>=loc[1]&&y<loc[1]+v.getHeight();
    }
    private boolean swipeExcluded(View v,float x,float y){
        if(v==null||v.getVisibility()!=View.VISIBLE||!rawIn(v,x,y)) return false;
        if(v instanceof EditText||v instanceof HorizontalScrollView||v instanceof SeekBar
            ||v instanceof Switch||v==scroll) return true;
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)
                if(swipeExcluded(g.getChildAt(i),x,y)) return true;
        }
        return false;
    }
    private void swipePage(int dir){
        int[] order={1,2,0,3}; int pos=-1;
        for(int i=0;i<4;i++) if(order[i]==curPage) pos=i;
        if(pos<0) return;
        int next=pos+dir;
        if(next<0||next>3) return;
        showPage(order[next]);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent ev){
        if(subView!=null||curPage>=4||navView==null||navView.getVisibility()!=View.VISIBLE)
            return super.dispatchTouchEvent(ev);
        switch(ev.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                swipeX=ev.getRawX(); swipeY=ev.getRawY();
                swipeTrack=true; swipeFired=false;
                swipeOnNav=rawIn(navView,swipeX,swipeY);
                View focus=getCurrentFocus();
                swipeSkip=!swipeOnNav&&((focus instanceof EditText)
                    ||(curPage>=0&&curPage<pages.length&&swipeExcluded(pages[curPage],swipeX,swipeY)));
                break;
            case MotionEvent.ACTION_MOVE:
                if(swipeFired) return true;
                if(swipeTrack&&!swipeSkip){
                    float dx=ev.getRawX()-swipeX, dy=ev.getRawY()-swipeY;
                    float thresh=dp(swipeOnNav?36:80);
                    if(Math.abs(dx)>thresh&&Math.abs(dx)>(swipeOnNav?1.2f:2.0f)*Math.abs(dy)){
                        swipeFired=true;
                        MotionEvent cancel=MotionEvent.obtain(ev);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        super.dispatchTouchEvent(cancel); cancel.recycle();
                        swipePage(dx<0?1:-1);
                        return true;
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                swipeTrack=false;
                if(swipeFired){ swipeFired=false; return true; }
                break;
        }
        return super.dispatchTouchEvent(ev);
    }
    private LinearLayout pageCol(String title){ return pageCol("盒子管家",title); }
    private LinearLayout pageCol(String en,String title){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(BG); c.setPadding(dp(18),dp(16),dp(18),dp(92));
        c.addView(header(en,title));
        TextView st=tv("先在连接页连上盒子 调试通道（默认 5555）",12,false);
        st.setTextColor(MUTED); st.setPadding(dp(2),0,0,dp(6)); c.addView(st);
        return c;
    }
    private boolean isAdbConnected(){ return adb!=null&&(adb.connected||adb.host()!=null); }
    private boolean isInstallConnected(){
        return isAdbConnected()||(telnet!=null&&telnet.isConnected()); }
    private String connStatusText(){
        if(isAdbConnected()) return "已连接电视 调试通道，可以直接操作。";
        if(telnet!=null&&telnet.isConnected()) return "已连接 唤醒通道（未连 调试通道）：装 APK 可用，其他功能需先连 调试通道。";
        return "未连接电视：可以先查看本页说明，执行操作时再提示去连接。";
    }
    private TextView connStatusView(){
        TextView t=tv(connStatusText(),12,true);
        t.setTextColor(isAdbConnected()?0xFF2FB457:0xFFFF8A2A);
        t.setBackground(rounded(isAdbConnected()?0xFFE4F6EA:0xFFFFF1DE,14));
        t.setPadding(dp(12),dp(10),dp(12),dp(10));
        return t;
    }
    private boolean adbReady(){
        if(isAdbConnected()) return true;
        append("[提示] 先连盒子 调试通道 再用此功能\n");
        new AlertDialog.Builder(this).setTitle("还没有连接电视")
            .setMessage("这个功能要先连上盒子 调试通道（默认 5555）。先 唤醒通道 登录开 调试服务，再切 调试通道 连接。")
            .setPositiveButton("去连接",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){showPage(1);}})
            .setNegativeButton("取消",null).show();
        return false;
    }
    private void shellAsync(final String cmd,final String label){
        new Thread(new Runnable(){public void run(){
            try{
                if(adb!=null&&(adb.connected||adb.host()!=null)){
                    String out=adb.exec(cmd);
                    append("["+label+"] "+(out.trim().length()>0?out.trim():"已发送")+"\n");
                }else if(telnet!=null&&telnet.isConnected()){
                    telnet.send(cmd+"\r\n"); append("["+label+"] 已经 唤醒通道 发送\n");
                }else{ append("[未连接] 先连 调试通道 或 唤醒通道\n"); toast("还没有连接电视，先去连接页连 调试通道"); }
            }catch(Exception e){append("["+label+" 失败] "+e+"\n");}
        }}).start();
    }
    private Button keyBtn(String label,final int code){
        Button b=btn(label,new View.OnClickListener(){public void onClick(View v){
            shellAsync("input keyevent "+code,label);}});
        return b;
    }

    private View regTool(View v,String title,String sub){
        v.setTag((title+" "+sub).toLowerCase()); toolItems.add(v); return v;
    }
    private View buildRemotePage(){
        LinearLayout c=pageCol("REMOTE · 操控","遥控器");
        LinearLayout card=whiteCard(); c.addView(card);
        String[][] rows={
            {"电源:26","主页:3","返回:4","菜单:82"},
            {"音量+:24","静音:164","音量-:25","设置:176"},
            {"频道+:166","上:19","频道-:167","播放/暂停:85"},
            {"左:21","确定:23","右:22","快进:90"},
            {"快退:89","下:20","停止:86","上一曲:88"}
        };
        for(String[] r:rows){
            LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
            for(String cell:r){
                String[] kv=cell.split(":");
                Button b=keyBtn(kv[0],Integer.parseInt(kv[1]));
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(56),1);
                if(row.getChildCount()>0)lp.setMargins(dp(8),0,0,0);
                row.addView(b,lp);
            }
            card.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),10,0));
        }
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        addWeighted(row,btn("截图看画面",new View.OnClickListener(){public void onClick(View v){screenshot();}}));
        addWeighted(row,btn("重启盒子",new View.OnClickListener(){public void onClick(View v){rebootDialog();}}));
        c.addView(row,margins(new LinearLayout.LayoutParams(-1,dp(52)),14,0));
        TextView tip=tv("按键经 调试按键 发送，盒子没遥控器时用。",12,false);
        tip.setTextColor(MUTED); c.addView(tip);
        ScrollView sv=new ScrollView(this); sv.addView(c); return sv;
    }
    private View buildAppsPage(){
        LinearLayout c=pageCol("APPS · 应用","应用管理");
        Button localBtn=btn("本机应用 · 安装到电视",new View.OnClickListener(){
            public void onClick(View v){localAppsDialog();}});
        primary(localBtn);
        c.addView(localBtn,margins(new LinearLayout.LayoutParams(-1,dp(52)),8,4));
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        final Button toggle=btn("用户应用",new View.OnClickListener(){public void onClick(View v){
            appSystem=!appSystem; ((Button)v).setText(appSystem?"系统应用":"用户应用"); loadApps(true);}});
        row.addView(toggle,new LinearLayout.LayoutParams(0,dp(48),1));
        Button refresh=btn("刷新",new View.OnClickListener(){public void onClick(View v){loadApps(true);}});
        LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(0,dp(48),1);
        rlp.setMargins(dp(8),0,0,0); row.addView(refresh,rlp);
        c.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),8,8));
        appHintTv=tv("未连接电视时列表为空，先去连接页连接 调试通道，再点刷新",12,false);
        appHintTv.setTextColor(MUTED); c.addView(appHintTv);
        appAdapter=new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,new ArrayList<String>()){
            public View getView(int pos,View cv,ViewGroup parent){
                LinearLayout row; TextView name,pkgTv;
                if(cv instanceof LinearLayout&&cv.getTag() instanceof TextView[]){
                    row=(LinearLayout)cv; TextView[] t=(TextView[])cv.getTag(); name=t[0]; pkgTv=t[1];
                }else{
                    row=new LinearLayout(MainActivity.this); row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(dp(14),dp(10),dp(14),dp(10));
                    name=tv("",16,true); name.setSingleLine(true);
                    name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    pkgTv=tv("",12,false); pkgTv.setTextColor(MUTED); pkgTv.setSingleLine(true);
                    pkgTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    row.addView(name); row.addView(pkgTv);
                    row.setTag(new TextView[]{name,pkgTv});
                }
                String pkg=getItem(pos); String label=appLabels.get(pkg);
                if(label==null||label.length()==0||label.equals(pkg)){
                    name.setText(pkg); pkgTv.setVisibility(View.GONE);
                }else{
                    name.setText(label); pkgTv.setText(pkg); pkgTv.setVisibility(View.VISIBLE);
                }
                return row;
            }};
        ListView lv=new ListView(this); lv.setAdapter(appAdapter);
        lv.setBackground(rounded(CARD,24)); lv.setDividerHeight(0); lv.setPadding(dp(6),dp(6),dp(6),dp(6));
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener(){
            public void onItemClick(AdapterView<?> parent,View v,int pos,long id){
                appActionDialog(appAdapter.getItem(pos));}});
        c.addView(lv,new LinearLayout.LayoutParams(-1,0,1));
        return c;
    }
    private void refreshAppList(final String q){
        handler.post(new Runnable(){public void run(){
            if(appAdapter==null)return;
            appAdapter.clear();
            String qq=q==null?"":q.trim().toLowerCase();
            for(String pkg:appPkgs){
                String label=appLabels.get(pkg);
                if(qq.length()==0||pkg.toLowerCase().contains(qq)
                    ||(label!=null&&label.toLowerCase().contains(qq))) appAdapter.add(pkg);
            }
            appAdapter.notifyDataSetChanged();
        }});
    }
    private void loadApps(){ loadApps(false); }
    // Tiny on-box helper (dex 035, runs on Android 4.4+): pushed to
    // /data/local/tmp and run via app_process; prints "pkg<TAB>label"
    // using PackageManager.loadLabel, the only reliable label source
    // over ADB (dumpsys package carries no resolved label).
    private static final String LABELS_DEX_B64=""
        +"ZGV4CjAzNQDsdb9pGuvo0COFuYM/VDm+IBfhRJ+55ETsCAAAcAAAAHhWNBIAAAAAAAAAAEwIAAAy"
        +"AAAAcAAAABAAAAA4AQAADAAAAHgBAAACAAAACAIAABEAAAAYAgAAAQAAAKACAAAsBgAAwAIAACYF"
        +"AAAoBQAAKwUAADMFAAA2BQAAPAUAAD8FAABCBQAARwUAAEsFAABPBQAAVAUAAF4FAABrBQAAggUA"
        +"AJUFAACsBQAAwQUAANUFAADpBQAABAYAABgGAAA0BgAAOgYAAD0GAABBBgAAVQYAAGoGAAB/BgAA"
        +"mwYAAL8GAADiBgAA6gYAAPEGAAD6BgAADgcAABgHAAAjBwAANgcAAEgHAABQBwAAWwcAAGEHAABm"
        +"BwAAbwcAAHgHAACEBwAAjgcAAJQHAACdBwAAAwAAAAUAAAALAAAADQAAAA4AAAAPAAAAEAAAABEA"
        +"AAASAAAAEwAAABQAAAAVAAAAFwAAABkAAAAaAAAAGwAAAAYAAAAEAAAAAAAAAAkAAAAEAAAA8AQA"
        +"AAgAAAAGAAAA+AQAAAoAAAAHAAAAAAUAAAYAAAAIAAAAAAAAAAcAAAAIAAAACAUAAAkAAAAJAAAA"
        +"EAUAAAkAAAAJAAAA8AQAAAoAAAALAAAAGAUAABcAAAAMAAAAAAAAABgAAAAMAAAA8AQAABgAAAAM"
        +"AAAAIAUAAAYABAAWAAAACgADACoAAAACAAkAAgAAAAIACwApAAAAAwAJACAAAAADAAoAKwAAAAQA"
        +"AQAhAAAABAAIACQAAAAGAAIAMAAAAAcACQACAAAABwAAACMAAAAHAAQALgAAAAgABQAsAAAACAAE"
        +"AC8AAAAJAAkAAgAAAAkABgAfAAAACQAHAB8AAAAJAAQALgAAAAsAAwAnAAAAAgAAAAEAAAAHAAAA"
        +"AAAAAAwAAAAAAAAAPAgAAAAAAAABAAEAAQAAAMUEAAAEAAAAcBAHAAAADgAOAAEAAwADAMkEAADd"
        +"AAAAGgAAABoBHABxEAQAAQAMARoCLQASAyM0DQBuMAUAIQQMAiM0DgASBW4wEABSBAwCGgQmACM1"
        +"DQBuMAUAQQUMASM0DgBuMBAAIQQMAW4QCAABAAwCGgQlACM1DQBuMAUAQgUMAiM0DgBuMBAAEgQM"
        +"AW4QCAABAAwCGgQiABIlI1YNABwHCABNBwYDYgcAABIYTQcGCG4wBQBCBgwCGgQdAHEQBAAEAAwE"
        +"GgYoACOHDQAaCR4AcRAEAAkADAlNCQcDbjAFAGQHDAQh1hIHNWdXAEYJDQcAACNaDgBNCQoDcRAG"
        +"AAMADAtNCwoIbjAQABIKDAojiw4ATQELA24wEACkCwwKOAoZAG4QCQAKAAwKEwsKABMMIABuMAoA"
        +"ugwMChMLCQBuMAoAugwMCm4QCwAKAAwKKAIHCigDDQoHCmILAQAiDAkAcBAMAAwAbiAOAJwADAka"
        +"DAEAbiAOAMkADAluIA4AqQAMCW4QDwAJAAwJbiADAJsA2AcHASiqKBoNDWIAAQAiAQkAcBAMAAEA"
        +"GgIEAG4gDgAhAAwBbiANANEADA1uEA8ADQAMDW4gAwDQAGINAQBuEAIADQAOAAAAAgAAAGgAAQBr"
        +"AAAALgAFAJ4AAAAcAAEAAgEFvgEBBZwBAgAOAAUBAA6H/+EBEg8BFg/DpWkf4YcBGg88AnkBHA4C"
        +"CzsbHgEYEFoAAAEAAAAIAAAAAQAAAAEAAAACAAAABwAOAAIAAAAAAAAAAQAAAAcAAAACAAAACAAN"
        +"AAEAAAAPAAAAAQkABjxpbml0PgABQwAERVJSCQABSQABTAADTENDAAJMSQACTEwAA0xMTAAITExh"
        +"YmVsczsAC0xhYmVscy5qYXZhABVMamF2YS9pby9QcmludFN0cmVhbTsAEUxqYXZhL2xhbmcvQ2xh"
        +"c3M7ABVMamF2YS9sYW5nL0V4Y2VwdGlvbjsAE0xqYXZhL2xhbmcvSW50ZWdlcjsAEkxqYXZhL2xh"
        +"bmcvT2JqZWN0OwASTGphdmEvbGFuZy9TdHJpbmc7ABlMamF2YS9sYW5nL1N0cmluZ0J1aWxkZXI7"
        +"ABJMamF2YS9sYW5nL1N5c3RlbTsAGkxqYXZhL2xhbmcvcmVmbGVjdC9NZXRob2Q7AARUWVBFAAFW"
        +"AAJWTAASW0xqYXZhL2xhbmcvQ2xhc3M7ABNbTGphdmEvbGFuZy9PYmplY3Q7ABNbTGphdmEvbGFu"
        +"Zy9TdHJpbmc7ABphbmRyb2lkLmFwcC5BY3Rpdml0eVRocmVhZAAiYW5kcm9pZC5jb250ZW50LnBt"
        +"LkFwcGxpY2F0aW9uSW5mbwAhYW5kcm9pZC5jb250ZW50LnBtLlBhY2thZ2VNYW5hZ2VyAAZhcHBl"
        +"bmQABWZsdXNoAAdmb3JOYW1lABJnZXRBcHBsaWNhdGlvbkluZm8ACGdldENsYXNzAAlnZXRNZXRo"
        +"b2QAEWdldFBhY2thZ2VNYW5hZ2VyABBnZXRTeXN0ZW1Db250ZXh0AAZpbnZva2UACWxvYWRMYWJl"
        +"bAAEbWFpbgADb3V0AAdwcmludGxuAAdyZXBsYWNlAApzeXN0ZW1NYWluAAh0b1N0cmluZwAEdHJp"
        +"bQAHdmFsdWVPZgCcAX5+RDh7ImJhY2tlbmQiOiJkZXgiLCJjb21waWxhdGlvbi1tb2RlIjoiZGVi"
        +"dWciLCJoYXMtY2hlY2tzdW1zIjpmYWxzZSwibWluLWFwaSI6MTksInNoYS0xIjoiZmFjZWRmNDFi"
        +"YmQyOGI1NjNkMWU5ZTA5YzVmNzJkN2M1Y2E1OThkNSIsInZlcnNpb24iOiI4LjIuMi1kZXYifQAA"
        +"AAIAAIGABMAFAQnYBQAADQAAAAAAAAABAAAAAAAAAAEAAAAyAAAAcAAAAAIAAAAQAAAAOAEAAAMA"
        +"AAAMAAAAeAEAAAQAAAACAAAACAIAAAUAAAARAAAAGAIAAAYAAAABAAAAoAIAAAEgAAACAAAAwAIA"
        +"AAMgAAACAAAAxQQAAAEQAAAHAAAA8AQAAAIgAAAyAAAAJgUAAAAgAAABAAAAPAgAAAAQAAABAAAA"
        +"TAgAAA==";
    private static String knownLabel(String pkg){
        // fallback names for common TV packages when the helper can't run
        if(pkg.equals("app.orchard.tv"))return "Aerial 桌面";
        if(pkg.equals("app.halotv.launcher"))return "HaloTV 桌面";
        if(pkg.equals("app.halotv.launcher.lite"))return "HaloTV 桌面轻量版";
        if(pkg.equals("com.cibn.tv"))return "CIBN";
        if(pkg.equals("com.dangbeimarket"))return "当贝市场";
        if(pkg.equals("com.dangbei.tvlauncher"))return "当贝桌面";
        if(pkg.equals("com.shafa.launcher"))return "沙发桌面";
        if(pkg.equals("com.amazon.tv.leanbacklauncher"))return "Leanback 桌面";
        if(pkg.equals("me.efesser.flauncher"))return "FLauncher 桌面";
        if(pkg.equals("com.gitvdemo.video"))return "银河奇异果";
        if(pkg.equals("com.ktcp.video"))return "云视听极光";
        if(pkg.equals("com.hunantv.imgo.activity"))return "芒果TV";
        if(pkg.equals("com.youku.tv"))return "优酷TV";
        if(pkg.equals("com.tencent.qqmusictv"))return "QQ音乐TV版";
        if(pkg.equals("tv.danmaku.bili")||pkg.equals("com.bilibili.tv"))return "哔哩哔哩";
        if(pkg.equals("org.xbmc.kodi"))return "Kodi";
        if(pkg.equals("com.mxtech.videoplayer.ad")||pkg.equals("com.mxtech.videoplayer.pro"))return "MX Player";
        if(pkg.equals("com.google.android.youtube.tv"))return "YouTube TV";
        if(pkg.equals("com.netflix.ninja"))return "Netflix";
        if(pkg.equals("com.amazon.amazonvideo.livingroom"))return "Prime Video";
        if(pkg.equals("com.disney.disneyplus"))return "Disney+";
        if(pkg.equals("com.spotify.tv.android"))return "Spotify";
        if(pkg.equals("com.plexapp.android"))return "Plex";
        if(pkg.equals("com.android.settings"))return "设置";
        if(pkg.equals("com.android.vending"))return "Google Play";
        if(pkg.equals("com.sohu.inputmethod.sogouoem"))return "搜狗输入法";
        if(pkg.equals("com.hisense.store.tv"))return "巨好看应用";
        if(pkg.equals("com.hisense.tv.gamecenter"))return "巨好玩应用";
        if(pkg.equals("com.hisense.hitv.shopping"))return "巨好看购物";
        if(pkg.equals("com.aijia.launcher"))return "爱家桌面";
        if(pkg.equals("com.xiaobaifile.tv"))return "小白文件管理器";
        if(pkg.equals("com.hpplay.happyplay.awnew"))return "乐播投屏";
        if(pkg.equals("com.cmcc.autolog"))return "移动日志";
        if(pkg.equals("com.droidlogic"))return "系统服务";
        if(pkg.equals("com.skyworthdigital.settings"))return "创维设置";
        if(pkg.equals("com.skyworth.autotest"))return "创维测试";
        if(pkg.equals("com.skyworth.android.tr069"))return "创维远程管理";
        if(pkg.equals("com.cibn.tv"))return "CIBN高清影视";
        if(pkg.equals("com.player.ku9"))return "酷9播放器";
        if(pkg.equals("com.xtest"))return "测试工具";
        if(pkg.equals("org.xinghe.tv")||pkg.contains("xinghe"))return "星河TV";
        // vendor / platform packages seen on TV boxes (helper may not run)
        if(pkg.startsWith("com.android.bluetooth"))return "蓝牙";
        if(pkg.startsWith("com.android.wifi")||pkg.contains("wifiservice"))return "WiFi服务";
        if(pkg.equals("com.android.provision"))return "开机引导";
        if(pkg.equals("com.android.captiveportallogin"))return "网络登录";
        if(pkg.equals("com.android.certinstaller"))return "证书安装";
        if(pkg.equals("com.android.documentsui"))return "文件";
        if(pkg.equals("com.android.externalstorage"))return "外部存储";
        if(pkg.startsWith("com.android.providers.media"))return "媒体存储";
        if(pkg.startsWith("com.android.providers"))return "系统数据";
        if(pkg.equals("com.android.printspooler"))return "打印服务";
        if(pkg.equals("com.android.wallpaper")||pkg.contains("wallpaper"))return "壁纸";
        if(pkg.contains("webview"))return "WebView";
        if(pkg.equals("com.android.gallery3d")||pkg.contains("gallery"))return "图库";
        if(pkg.contains("camera"))return "相机";
        if(pkg.contains("deskclock")||pkg.contains(".clock"))return "时钟";
        if(pkg.contains("calendar"))return "日历";
        if(pkg.contains("contacts"))return "联系人";
        if(pkg.contains("soundrecorder")||pkg.contains("recorder"))return "录音机";
        if(pkg.equals("com.android.music"))return "音乐";
        if(pkg.equals("com.android.video"))return "视频";
        if(pkg.contains("keychain"))return "钥匙串";
        if(pkg.contains("picotts")||pkg.contains("tts"))return "语音合成";
        if(pkg.contains("fusedlocation")||pkg.contains("location"))return "位置服务";
        if(pkg.contains("keyguard"))return "锁屏";
        if(pkg.contains("telephony")||pkg.contains("telecom"))return "电话服务";
        if(pkg.contains("permissioncontroller"))return "权限管理";
        if(pkg.contains("networkstack"))return "网络服务";
        if(pkg.contains("speech")||pkg.contains("voice"))return "语音助手";
        if(pkg.contains("assistant"))return "智能助手";
        if(pkg.contains("upgrade")||pkg.contains("fota")||pkg.contains(".update"))return "系统升级";
        if(pkg.contains("bluetooth"))return "蓝牙";
        if(pkg.contains("cast")||pkg.contains("airplay")||pkg.contains("dlna")||pkg.contains("miracast"))return "投屏";
        if(pkg.contains("iptv")||pkg.contains(".live"))return "电视直播";
        if(pkg.contains("children")||pkg.contains("kids")||pkg.contains("child"))return "儿童";
        if(pkg.contains("education"))return "教育";
        if(pkg.contains("karaoke"))return "K歌";
        if(pkg.contains("remote"))return "遥控";
        if(pkg.contains("screensaver"))return "屏保";
        if(pkg.contains("download"))return "下载";
        if(pkg.contains("backup"))return "备份";
        if(pkg.contains("security"))return "安全";
        if(pkg.contains("account"))return "账号";
        if(pkg.contains("coocaa"))return "酷开系统应用";
        if(pkg.contains("tianci"))return "创维系统应用";
        if(pkg.contains("jamdeo"))return "海信系统应用";
        if(pkg.contains("keylab"))return "语音助手";
        if(pkg.contains("vidaa")||pkg.contains("vidda"))return "VIDAA系统应用";
        if(pkg.contains("mstar"))return "晨星系统应用";
        if(pkg.contains("mediatek"))return "联发科系统应用";
        if(pkg.contains("amlogic")||pkg.contains("droidlogic"))return "晶晨系统服务";
        if(pkg.contains("realtek"))return "瑞昱系统应用";
        if(pkg.contains("hisilicon"))return "海思系统应用";
        if(pkg.contains("rockchip"))return "瑞芯微系统应用";
        if(pkg.contains("allwinner")||pkg.contains("sunxi"))return "全志系统应用";
        if(pkg.contains("qualcomm"))return "高通系统应用";
        if(pkg.contains("google"))return "谷歌系统应用";
        if(pkg.startsWith("com.android.")||pkg.startsWith("android."))return "安卓系统应用";
        if(pkg.contains("skyworth"))return "创维系统应用";
        if(pkg.contains("hisense"))return "海信系统应用";
        if(pkg.contains("tcl"))return "TCL系统应用";
        if(pkg.contains("changhong"))return "长虹系统应用";
        if(pkg.contains("konka"))return "康佳系统应用";
        if(pkg.contains("haier"))return "海尔系统应用";
        if(pkg.contains("xiaomi")||pkg.contains("mitv"))return "小米系统应用";
        if(pkg.contains("cmcc")||pkg.contains("chinamobile"))return "移动系统应用";
        if(pkg.contains("dangbei"))return "当贝应用";
        if(pkg.contains("shafa"))return "沙发应用";
        if(pkg.contains("launcher"))return "桌面";
        if(pkg.contains("inputmethod")||pkg.contains("ime"))return "输入法";
        if(pkg.contains("settings"))return "设置";
        if(pkg.contains("browser"))return "浏览器";
        if(pkg.contains("weather"))return "天气";
        if(pkg.contains("music"))return "音乐";
        if(pkg.contains("video")||pkg.contains("movie"))return "影视";
        if(pkg.contains("game"))return "游戏";
        if(pkg.contains("store")||pkg.contains("market")||pkg.contains("shop"))return "应用商店";
        if(pkg.contains("file"))return "文件管理";
        return null;
    }
    private static boolean hasCjk(String t){
        if(t==null) return false;
        for(int i=0;i<t.length();i++){ char ch=t.charAt(i);
            if(ch>=0x4E00&&ch<=0x9FFF) return true; }
        return false;
    }
    private String labelOf(String pkg){
        String l=appLabels.get(pkg);
        String k=knownLabel(pkg);
        // helper may return the English label; a Chinese known name wins
        if(k!=null&&hasCjk(k)&&!hasCjk(l)) return k;
        if(l!=null&&l.length()>0&&!l.equals(pkg)) return l;
        return k!=null?k:pkg;
    }
    private String displayPkg(String pkg){
        String l=labelOf(pkg);
        return l.equals(pkg)?pkg:l+"\n"+pkg;
    }
    private String displayPkgList(List<String> pkgs){
        StringBuilder sb=new StringBuilder();
        for(String pkg:pkgs){ if(sb.length()>0)sb.append("\n"); sb.append(displayPkg(pkg)); }
        return sb.toString();
    }
    private String[] compLabels(List<String> comps){
        String[] out=new String[comps.size()];
        for(int i=0;i<comps.size();i++) out[i]=displayComp(comps.get(i));
        return out;
    }
    private String displayComp(String comp){
        String pkg=compPkg(comp); String l=labelOf(pkg);
        return l.equals(pkg)?comp:l+"\n"+comp;
    }
    /** Fill appLabels for pkgs: on-box helper first, known-name fallback.
        Returns how many got a real (non-package) name. Blocking. */
    private int fetchAppLabels(List<String> pkgs){
        int named=0;
        List<String> missing=new ArrayList<String>();
        for(String pkg:pkgs) if(!appLabels.containsKey(pkg)) missing.add(pkg);
        for(int attempt=0;attempt<3&&!missing.isEmpty();attempt++){
            try{
                byte[] dex=android.util.Base64.decode(LABELS_DEX_B64,android.util.Base64.DEFAULT);
                adb.push(new ByteArrayInputStream(dex),"/data/local/tmp/nettool_labels.dex",dex.length);
                int batch=attempt==0?60:20;
                int got=0; String lastErr="";
                for(int i=0;i<missing.size();i+=batch){
                    StringBuilder cmd=new StringBuilder(
                        "CLASSPATH=/data/local/tmp/nettool_labels.dex app_process /system/bin Labels");
                    for(int j=i;j<Math.min(i+batch,missing.size());j++) cmd.append(' ').append(missing.get(j));
                    cmd.append(" 2>&1; echo __rc:$?");
                    String out=adb.exec(cmd.toString());
                    for(String line:out.split("\n")){
                        int tab=line.indexOf('\t');
                        if(tab>0){
                            String pkg=line.substring(0,tab).trim();
                            String label=line.substring(tab+1).trim();
                            if(label.length()>0&&!label.equals(pkg)){appLabels.put(pkg,label);got++;}
                        }else if(line.contains("__rc:")&&!line.contains("__rc:0")) lastErr=line.trim();
                        else if(line.toLowerCase().contains("exception")||line.toLowerCase().contains("error")
                            ||line.contains("not found")||line.contains("Permission")) lastErr=line.trim();
                    }
                }
                append("[应用名] 第"+(attempt+1)+"次读取：拿到 "+got+" 个"
                    +(lastErr.length()>0?"，助手报错："+lastErr:"")+"\n");
                if(got>0&&attempt>0) break;
                if(got==0&&attempt==2) append("[应用名] 助手三次都没读到（盒子可能不支持 app_process/dex），改用内置中文对照\n");
            }catch(Exception e){
                append("[应用名] 第"+(attempt+1)+"次读取失败："+e
                    +"（调试通道 可能断开/推送失败，自动重试）\n");
                try{Thread.sleep(800);}catch(Exception ignored){}
            }
            missing.clear();
            for(String pkg:pkgs) if(!appLabels.containsKey(pkg)) missing.add(pkg);
        }
        for(String pkg:pkgs){
            if(!appLabels.containsKey(pkg)){
                String k=knownLabel(pkg);
                if(k!=null) appLabels.put(pkg,k);
            }
            if(appLabels.containsKey(pkg)) named++;
        }
        if(named<pkgs.size()) append("[应用名] 共 "+pkgs.size()+" 个，"+named
            +" 个有中文名，"+(pkgs.size()-named)+" 个仍显示包名\n");
        return named;
    }
    private void loadApps(boolean prompt){
        if(adb==null||!(adb.connected||adb.host()!=null)){
            if(appHintTv!=null)appHintTv.setText("还没有连接电视：先连 调试通道（默认 5555），再点刷新");
            if(prompt) adbReady();
            return;
        }
        if(appHintTv!=null)appHintTv.setText("读取中…");
        new Thread(new Runnable(){public void run(){
            try{
                String out=adb.exec("pm list packages "+(appSystem?"-s":"-3"));
                List<String> list=new ArrayList<String>();
                for(String line:out.split("\n")){
                    line=line.trim();
                    if(line.startsWith("package:")) list.add(line.substring(8).trim());
                }
                Collections.sort(list);
                appPkgs=list; refreshAppList(appFilter);
                handler.post(new Runnable(){public void run(){
                    if(appHintTv!=null)appHintTv.setText("共 "+appPkgs.size()+" 个，正在读取软件名…");}});
                final int named=fetchAppLabels(list);
                // sort by software name, unnamed (package-only) last
                Collections.sort(appPkgs,new Comparator<String>(){
                    public int compare(String a,String b){
                        String la=appLabels.get(a), lb=appLabels.get(b);
                        if(la==null&&lb==null) return a.compareTo(b);
                        if(la==null) return 1;
                        if(lb==null) return -1;
                        int c=la.compareTo(lb); return c!=0?c:a.compareTo(b);
                    }});
                refreshAppList(appFilter);
                handler.post(new Runnable(){public void run(){
                    if(appHintTv!=null)appHintTv.setText("共 "+appPkgs.size()+" 个（"
                        +named+" 个有软件名），点应用可启动/冻结/卸载");}});
                append("[应用] 已加载 "+list.size()+" 个"+(appSystem?"系统":"用户")
                    +"应用，其中 "+named+" 个读到软件名\n");
            }catch(Exception e){
                append("[应用列表失败] "+e+"\n");
                handler.post(new Runnable(){public void run(){
                    if(appHintTv!=null)appHintTv.setText("读取失败："+e.getMessage()
                        +"（调试通道 可能已断开，去连接页重连后点刷新）");}});
            }
        }}).start();
    }
    private void appActionDialog(final String pkg){
        if(pkg==null)return;
        String label=appLabels.get(pkg);
        new AlertDialog.Builder(this)
        .setTitle(label!=null&&!label.equals(pkg)?label+"\n"+pkg:pkg)
        .setItems(new String[]{"启动","冻结（disable）","解冻（enable）","卸载","查看路径/版本"},
        new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,int w){
            if(w==0) shellAsync("monkey -p "+pkg+" -c android.intent.category.LAUNCHER 1","启动 "+pkg);
            else if(w==1) shellAsync("pm disable-user --user 0 "+pkg,"冻结 "+pkg);
            else if(w==2) shellAsync("pm enable "+pkg,"解冻 "+pkg);
            else if(w==3){
                new AlertDialog.Builder(MainActivity.this).setTitle("卸载 "+pkg+"？")
                .setPositiveButton("卸载",new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface dd,int ww){
                        shellAsync("pm uninstall "+pkg,"卸载 "+pkg);
                        handler.postDelayed(new Runnable(){public void run(){loadApps();}},2500);}})
                .setNegativeButton("取消",null).show();
            }
            else shellAsync("pm path "+pkg+"; dumpsys package "+pkg+" | grep -m1 versionName","信息 "+pkg);
        }}).show();
    }
    private View.OnClickListener act(final int what){
        return new View.OnClickListener(){public void onClick(View v){
            if(what==0)screenshotPage(); else if(what==1)scanDialog();
            else if(what==2)deviceSummaryDialog(); else if(what==3)filesDialog();
            else if(what==4)desktopPage(); else if(what==5)rebootDialog();
            else if(what==6)installApkMenu(); else if(what==7)showPage(5);
            else if(what==8)guardPage(); else if(what==9)slimPage();
            else if(what==10)restorePage(); else if(what==11)channelPage();
            else if(what==12)autostartPage(); else if(what==13)emergencyPage();
            else if(what==14)localAppsPage(); else if(what==15)zteCalcDialog();
            else if(what==16)remotePage(); else if(what==17)adbGuidePage(); else if(what==18)diagnosticReport();
        }};
    }
    private View divider(LinearLayout c){
        View d=new View(this); d.setBackgroundColor(GREY);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(1));
        lp.setMargins(dp(74),0,dp(16),0); c.addView(d,lp); return d;
    }
    private View buildHomePage(){
        toolItems.clear(); toolChrome.clear(); toolQuickCard=null;
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(BG); c.setPadding(dp(18),dp(16),dp(18),dp(16));
        c.addView(header("TOOLS · 快捷工具","工具"));
        // device status card
        LinearLayout dev=whiteCard();
        LinearLayout devRow=new LinearLayout(this); devRow.setOrientation(LinearLayout.HORIZONTAL);
        devRow.setGravity(Gravity.CENTER_VERTICAL);
        devRow.addView(moduleIcon("device",0xFFE3EEFF,BLUE),new LinearLayout.LayoutParams(dp(56),dp(56)));
        LinearLayout tx=new LinearLayout(this); tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(14),0,0,0);
        deviceStatusTv=tv("还没有连接电视",19,true); tx.addView(deviceStatusTv);
        TextView sub=tv("点「去连接」输入电视 IP，或扫局域网自动查找",12,false);
        sub.setTextColor(MUTED); tx.addView(sub);
        devRow.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
        dev.addView(devRow);
        LinearLayout devBtns=new LinearLayout(this); devBtns.setOrientation(LinearLayout.HORIZONTAL);
        Button goConn=btn("去连接",go(1)); primary(goConn); addWeighted(devBtns,goConn);
        addWeighted(devBtns,btn("自动查找",act(1)));
        addWeighted(devBtns,btn("设备摘要",act(2)));
        dev.addView(devBtns,margins(new LinearLayout.LayoutParams(-1,dp(46)),14,0));
        c.addView(dev,margins(new LinearLayout.LayoutParams(-1,-2),8,0)); toolChrome.add(dev);

        { View sec=section("REMOTE · 操控","遥控与工具"); c.addView(sec); toolChrome.add(sec); }
        addPair(c,regTool(featureCard("remote",0xFFE3EEFF,BLUE,"遥控器","手机变电视遥控器",act(16)),"遥控器","手机变电视遥控器"),
                  regTool(featureCard("screenshot",0xFFE4F6EA,0xFF2FB457,"截图","一键截取电视画面",act(0)),"截图","一键截取电视画面"));
        addPair(c,regTool(featureCard("adb",0xFFFFF1DE,0xFFFF8A2A,"开启调试通道","各品牌电视开启方法",act(17)),"开启调试通道","各品牌电视开启方法"),
                  regTool(featureCard("shell",0xFFEEF0F3,0xFF191919,"Shell","命令行控制电视",go(1)),"Shell","命令行控制电视"));

        { View sec=section("APPS · 应用","应用与文件"); c.addView(sec); toolChrome.add(sec); }
        addPair(c,regTool(featureCard("apps",0xFFE3EEFF,BLUE,"应用管理","管理电视已装应用",go(2)),"应用管理","管理电视已装应用"),
                  regTool(featureCard("files",0xFFF1E9FF,0xFF8B5CF6,"文件互传","手机与盒子经 调试通道 互传",act(3)),"文件互传","手机与盒子经 调试通道 互传"));
        addPair(c,regTool(featureCard("local",0xFFE4F6EA,0xFF2FB457,"本机应用","把手机应用装到电视",act(14)),"本机应用","把手机应用装到电视"),
                  regTool(featureCard("log",0xFFEEF0F3,0xFF64748B,"系统日志","查看设备运行日志",act(7)),"系统日志","查看设备运行日志"));

        { View sec=section("QUICK · 快捷","快捷功能"); c.addView(sec); toolChrome.add(sec); }
        LinearLayout quick=new LinearLayout(this); quick.setOrientation(LinearLayout.VERTICAL);
        quick.setBackground(rounded(CARD,26)); quick.setElevation(dp(1));
        quick.setPadding(0,dp(6),0,dp(6));
        Object[][] rows={
            {"log",0xFFE3EEFF,BLUE,"诊断报告","连接/端口/VPN/设备信息一键生成",18},
            {"scan",0xFFF1E9FF,0xFF8B5CF6,"扫描 IP 找盒子","扫 5555/3000/23 并验回显",1},
            {"files",0xFFE4F6EA,0xFF2FB457,"文件互传","推送到盒子 / 从盒子拉取",3},
            {"desktop",0xFFE4F6EA,0xFF2FB457,"安装 TV 桌面","多个电视桌面可选，装好设为默认",4},
            {"guard",0xFFE3EEFF,BLUE,"桌面守护","守护桌面不被抢占",8},
            {"slim",0xFFFFF1DE,0xFFFF8A2A,"电视精简","识别预装应用，勾选即删",9},
            {"restore",0xFFE4F6EA,0xFF2FB457,"恢复已卸载应用","删错了用这个，一键装回",10},
            {"install",0xFFE3EEFF,BLUE,"APK 安装至电视","选安装包，点一个就装",6},
            {"channel",0xFFF1E9FF,0xFF8B5CF6,"传输通道体检","七条通道一次测完",11},
            {"autostart",0xFFE4F6EA,0xFF2FB457,"自启管理","禁止应用后台自启",12},
            {"emergency",0xFFFFE8E5,RED,"桌面应急","黑屏/桌面丢了才用",13},
            {"reboot",0xFFE3EEFF,BLUE,"重启快捷","重启 / 重启到 recovery",5},
            {"password",0xFFFFF1DE,0xFFFF8A2A,"调试动态密码","中兴盒子动态密码计算",15}
        };
        for(int i=0;i<rows.length;i++){
            if(i>0)toolChrome.add(divider(quick));
            quick.addView(regTool(listRow((String)rows[i][0],(Integer)rows[i][1],(Integer)rows[i][2],
                (String)rows[i][3],(String)rows[i][4],act((Integer)rows[i][5])),
                (String)rows[i][3],(String)rows[i][4]));
        }
        toolQuickCard=quick;
        c.addView(quick);
        c.setPadding(dp(18),dp(16),dp(18),dp(92));
        ScrollView sv=new ScrollView(this); sv.setBackgroundColor(BG); sv.addView(c);
        return sv;
    }
    private View buildSettingsPage(){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(BG); c.setPadding(dp(18),dp(16),dp(18),dp(92));
        c.addView(header("SETTINGS","设置"));
        c.addView(section("CONNECTION","连接偏好"));
        LinearLayout conn=new LinearLayout(this); conn.setOrientation(LinearLayout.VERTICAL);
        conn.setBackground(rounded(CARD,26)); conn.setElevation(dp(1)); conn.setPadding(0,dp(6),0,dp(6));
        View adbRow=listRow("port",0xFFE3EEFF,BLUE,"默认 调试通道 端口",prefs.getString("def_adb_port","5555"),
            new View.OnClickListener(){public void onClick(View v){editPref("def_adb_port","默认 调试通道 端口","5555",true);}});
        setAdbPortSub=rowSub(adbRow); conn.addView(adbRow);
        divider(conn);
        View telRow=listRow("telnet",0xFFE4F6EA,0xFF2FB457,"默认 唤醒通道 端口",prefs.getString("def_telnet_port","23"),
            new View.OnClickListener(){public void onClick(View v){editPref("def_telnet_port","默认 唤醒通道 端口","23",true);}});
        setTelnetPortSub=rowSub(telRow); conn.addView(telRow);
        divider(conn);
        String sp=prefs.getString("scan_prefix","");
        View scanRow=listRow("scan",0xFFF1E9FF,0xFF8B5CF6,"扫描网段",sp.length()>0?sp+"0/24":"自动（跟随当前 IP）",
            new View.OnClickListener(){public void onClick(View v){editPref("scan_prefix","扫描网段前缀，如 192.168.10.（留空自动）","",false);}});
        setScanSub=rowSub(scanRow); conn.addView(scanRow);
        divider(conn);
        conn.addView(listRow("connect",0xFFFFF1DE,0xFFFF8A2A,"连接电视","唤醒通道 / 调试通道 终端",go(1)));
        c.addView(conn);
        c.addView(section("MAINTENANCE","维护"));
        LinearLayout maint=new LinearLayout(this); maint.setOrientation(LinearLayout.VERTICAL);
        maint.setBackground(rounded(CARD,26)); maint.setElevation(dp(1)); maint.setPadding(0,dp(6),0,dp(6));
        maint.addView(listRow("update",0xFFE3EEFF,BLUE,"检查更新","当前 v"+appVersion()+"，点此检查",
            new View.OnClickListener(){public void onClick(View v){updateDialog();}}));
        divider(maint);
        View autoRow=listRow("autoupdate",0xFFE4F6EA,0xFF2FB457,"自动检查更新",prefs.getBoolean("auto_update",true)?"开":"关",
            new View.OnClickListener(){public void onClick(View v){
                boolean nv=!prefs.getBoolean("auto_update",true);
                prefs.edit().putBoolean("auto_update",nv).apply();
                // update the row in place: rebuilding the page jumped
                // the settings scroll back to the top on every tap
                if(setAutoUpdateSub!=null) setAutoUpdateSub.setText(nv?"开":"关");
                toast("自动检查更新已"+(nv?"打开":"关闭"));
                append("[设置] 自动检查更新 "+(nv?"开":"关")+"\n");}});
        setAutoUpdateSub=rowSub(autoRow); maint.addView(autoRow);
        divider(maint);
        View darkRow=listRow("settings",0xFFEEF0F3,0xFF64748B,"深色模式",themeModeLabel(),
            new View.OnClickListener(){public void onClick(View v){
                final String[] opts={"跟随系统","浅色","深色"};
                new AlertDialog.Builder(MainActivity.this).setTitle("深色模式")
                    .setSingleChoiceItems(opts,themeMode,new DialogInterface.OnClickListener(){
                        public void onClick(DialogInterface d,int w){
                            prefs.edit().putInt("theme_mode",w).remove("dark_mode").commit();
                            d.dismiss(); recreate();
                        }}).setNegativeButton("取消",null).show();}});
        setDarkSub=rowSub(darkRow); maint.addView(darkRow);
        divider(maint);
        maint.addView(listRow("log",0xFFEEF0F3,0xFF64748B,"系统日志","查看设备运行日志",act(7)));
        divider(maint);
        // 装 APK 只保留连接页「装APK」一个入口（工具页快捷同走 installApkMenu），
        // 设置里不再重复放「安装包」，避免两个入口看着冲突
        maint.addView(listRow("local",0xFFE4F6EA,0xFF2FB457,"本机应用","把手机应用装到电视",act(14)));
        c.addView(maint);
        TextView ver=tv("盒子管家 v"+appVersion()+"（原 NetTool，versionCode "+appVersionCode()+"）",12,false);
        ver.setTextColor(MUTED); ver.setGravity(Gravity.CENTER);
        c.addView(ver,margins(new LinearLayout.LayoutParams(-1,-2),18,0));
        ScrollView sv=new ScrollView(this); sv.setBackgroundColor(BG); sv.addView(c); return sv;
    }
    private void editPref(final String key,String title,String def,final boolean numeric){
        final EditText e=edit(prefs.getString(key,def),"");
        if(numeric)e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setSelection(e.getText().length());
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18),dp(10),dp(18),dp(4)); box.addView(e);
        new AlertDialog.Builder(this).setTitle(title).setView(box)
        .setPositiveButton("保存",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                String val=e.getText().toString().trim();
                if(numeric){
                    int port=-1;
                    try{port=Integer.parseInt(val);}catch(Exception ex){}
                    if(port<1||port>65535){ toast("端口要填 1-65535"); return; }
                    val=String.valueOf(port);
                }
                // commit (not apply) so the value is on disk immediately,
                // then update the settings row in place (rebuilding the
                // page reset its scroll to the top), and push it into
                // the connection page port box right away.
                prefs.edit().putString(key,val).commit();
                if(key.equals("def_adb_port")&&setAdbPortSub!=null) setAdbPortSub.setText(val);
                if(key.equals("def_telnet_port")&&setTelnetPortSub!=null) setTelnetPortSub.setText(val);
                if(key.equals("scan_prefix")&&setScanSub!=null)
                    setScanSub.setText(val.length()>0?val+"0/24":"自动（跟随当前 IP）");
                // No setMode() here: it would reset the connection-page
                // port box to the default, losing a probed/manual port
                // when saving an unrelated preference.
                if(key.equals("def_telnet_port")&&!adbMode) portEt.setText(val);
                if(key.equals("def_adb_port")&&adbMode) portEt.setText(val);
                append("[设置] "+key+" 已保存为 "+val+"\n");
                toast("已保存："+val);
            }})
        .setNegativeButton("取消",null).show();
    }
    // ---- log page: keyword + lines + level ----
    private EditText logKeyword; private TextView logOutput;
    private int logLines=500; private String logLevel="全部";
    private Button[] logLineBtns, logLevelBtns;
    private void paintChips(Button[] bs,int sel){
        for(int i=0;i<bs.length;i++){
            if(i==sel){bs[i].setBackground(rounded(BLUE,14));bs[i].setTextColor(Color.WHITE);}
            else{bs[i].setBackground(rounded(GREY,14));bs[i].setTextColor(TEXT);}
        }
    }
    private View buildLogPage(){
        LinearLayout c=pageCol("LOG · 日志","系统日志");
        Button logBack=btn("‹",new View.OnClickListener(){
            public void onClick(View v){showPage(pageReturn);}});
        logBack.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,26);
        logBack.setBackground(rounded(CARD,24)); logBack.setElevation(dp(1));
        logBack.setContentDescription("返回上级页面");
        c.addView(logBack,0,new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout card=whiteCard();
        logKeyword=edit("","关键词筛选，如 error / 包名 / Activity");
        card.addView(logKeyword,new LinearLayout.LayoutParams(-1,dp(48)));
        final int[] lineVals={200,500,1000,2000};
        LinearLayout lr=new LinearLayout(this); lr.setOrientation(LinearLayout.HORIZONTAL);
        logLineBtns=new Button[lineVals.length];
        for(int i=0;i<lineVals.length;i++){ final int idx=i;
            logLineBtns[i]=btn(lineVals[i]+" 行",new View.OnClickListener(){
                public void onClick(View v){logLines=lineVals[idx];paintChips(logLineBtns,idx);}});
            addWeighted(lr,logLineBtns[i]);
        }
        card.addView(lr,margins(new LinearLayout.LayoutParams(-1,dp(42)),10,0));
        final String[] levels={"全部","错误","警告","信息","调试"};
        LinearLayout vr=new LinearLayout(this); vr.setOrientation(LinearLayout.HORIZONTAL);
        logLevelBtns=new Button[levels.length];
        for(int i=0;i<levels.length;i++){ final int idx=i;
            logLevelBtns[i]=btn(levels[i],new View.OnClickListener(){
                public void onClick(View v){logLevel=levels[idx];paintChips(logLevelBtns,idx);}});
            addWeighted(vr,logLevelBtns[i]);
        }
        card.addView(vr,margins(new LinearLayout.LayoutParams(-1,dp(42)),8,0));
        LinearLayout br=new LinearLayout(this); br.setOrientation(LinearLayout.HORIZONTAL);
        Button refresh=btn("刷新日志",new View.OnClickListener(){public void onClick(View v){loadLog();}});
        primary(refresh); addWeighted(br,refresh);
        addWeighted(br,btn("清空缓冲",new View.OnClickListener(){
            public void onClick(View v){shellAsync("logcat -c","清空日志");}}));
        addWeighted(br,btn("分享",new View.OnClickListener(){public void onClick(View v){
            Intent i=new Intent(Intent.ACTION_SEND); i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT,"系统日志");
            i.putExtra(Intent.EXTRA_TEXT,logOutput.getText().toString());
            try{startActivity(Intent.createChooser(i,"分享日志"));}catch(Exception e){append("[分享失败] "+e+"\n");}}}));
        card.addView(br,margins(new LinearLayout.LayoutParams(-1,dp(46)),10,0));
        c.addView(card);
        ScrollView sv=new ScrollView(this); sv.setBackground(rounded(DARK,24));
        logOutput=new TextView(this); logOutput.setTextColor(0xFFE8EAED);
        logOutput.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,11);
        logOutput.setTypeface(android.graphics.Typeface.MONOSPACE);
        logOutput.setTextIsSelectable(true); logOutput.setPadding(dp(12),dp(10),dp(12),dp(10));
        logOutput.setText("连上盒子 调试通道 后点「刷新日志」。可按关键词、行数、级别筛选。");
        sv.addView(logOutput);
        c.addView(sv,margins(new LinearLayout.LayoutParams(-1,0,1),12,0));
        paintChips(logLineBtns,1); paintChips(logLevelBtns,0);
        return c;
    }
    private void loadLog(){
        if(adb==null||!(adb.connected||adb.host()!=null)){
            logOutput.setText("未连接 调试通道。先到「连接」页连上盒子（默认 5555）。"); return;
        }
        final String kw=logKeyword.getText().toString().trim().toLowerCase();
        final String lvl=logLevel; final int lines=logLines;
        logOutput.setText("读取中…");
        new Thread(new Runnable(){public void run(){
            try{
                String spec="错误".equals(lvl)?" *:E":"警告".equals(lvl)?" *:W"
                    :"信息".equals(lvl)?" *:I":"调试".equals(lvl)?" *:D":"";
                String out=adb.exec("logcat -d -t "+lines+spec);
                StringBuilder sb=new StringBuilder(); int kept=0;
                for(String line:out.split("\n")){
                    if(kw.length()>0&&!line.toLowerCase().contains(kw)) continue;
                    sb.append(line).append("\n"); kept++;
                }
                final String text=kept==0?"（没有匹配的日志行）":sb.toString();
                final int k=kept;
                handler.post(new Runnable(){public void run(){
                    logOutput.setText(text);
                    append("[系统日志] "+lvl+" / "+lines+" 行，筛选后 "+k+" 行\n");}});
            }catch(Exception e){
                handler.post(new Runnable(){public void run(){logOutput.setText("读取失败："+e);}});
            }
        }}).start();
    }
    // ---- local (phone) apps -> install to TV ----
    private AlertDialog localAppsDlg=null;
    private void localAppsDialog(){
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16),dp(10),dp(16),dp(10)); box.setBackgroundColor(BG);
        box.addView(connStatusView(),margins(new LinearLayout.LayoutParams(-1,-2),0,10));
        Button pick=btn("从手机存储选择 APK",new View.OnClickListener(){
            public void onClick(View v){pickApk();}});
        primary(pick); box.addView(pick,new LinearLayout.LayoutParams(-1,dp(50)));
        final EditText search=edit("","搜索手机里的应用名称或包名");
        box.addView(search,margins(new LinearLayout.LayoutParams(-1,dp(48)),10,8));
        final TextView count=tv("读取中…",12,false); count.setTextColor(MUTED); box.addView(count);
        final List<android.content.pm.ApplicationInfo> all=new ArrayList<android.content.pm.ApplicationInfo>();
        final List<android.content.pm.ApplicationInfo> shown=new ArrayList<android.content.pm.ApplicationInfo>();
        final BaseAdapter adapter=new BaseAdapter(){
            public int getCount(){return shown.size();}
            public Object getItem(int i){return shown.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View cv,ViewGroup parent){
                final android.content.pm.ApplicationInfo ai=shown.get(i);
                LinearLayout row=new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(rounded(CARD,20)); row.setPadding(dp(12),dp(10),dp(12),dp(10));
                ImageView iv=new ImageView(MainActivity.this);
                try{iv.setImageDrawable(ai.loadIcon(getPackageManager()));}catch(Exception ignored){}
                row.addView(iv,new LinearLayout.LayoutParams(dp(46),dp(46)));
                LinearLayout tx=new LinearLayout(MainActivity.this); tx.setOrientation(LinearLayout.VERTICAL);
                tx.setPadding(dp(12),0,0,0);
                String label; try{label=String.valueOf(ai.loadLabel(getPackageManager()));}
                catch(Exception e){label=ai.packageName;}
                TextView t=tv(label,15,true); t.setSingleLine(true); tx.addView(t);
                long sz=0; try{sz=new File(ai.sourceDir).length();}catch(Exception ignored){}
                String ver=""; try{ver=getPackageManager().getPackageInfo(ai.packageName,0).versionName;}
                catch(Exception ignored){}
                TextView st=tv(ai.packageName+"\n"+ver+" · "+(sz/1024/1024)+" MB",11,false);
                st.setTextColor(MUTED); tx.addView(st);
                row.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
                Button ins=btn("安装",new View.OnClickListener(){
                    public void onClick(View v){installLocalApp(ai);}});
                primary(ins);
                row.addView(ins,new LinearLayout.LayoutParams(dp(76),dp(42)));
                LinearLayout wrap=new LinearLayout(MainActivity.this);
                wrap.setOrientation(LinearLayout.VERTICAL); wrap.setPadding(0,dp(5),0,dp(5));
                wrap.addView(row); return wrap;
            }
        };
        final ListView lv=new ListView(this); lv.setAdapter(adapter); lv.setDividerHeight(0);
        box.addView(lv,new LinearLayout.LayoutParams(-1,dp(460)));
        final AlertDialog dlg=new AlertDialog.Builder(this).setTitle("本机应用").setView(box)
            .setNegativeButton("关闭",null).create();
        localAppsDlg=dlg;
        search.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int d){}
            public void onTextChanged(CharSequence s,int a,int b,int d){
                String q=s.toString().trim().toLowerCase(); shown.clear();
                for(android.content.pm.ApplicationInfo ai:all){
                    String label=""; try{label=String.valueOf(ai.loadLabel(getPackageManager()));}
                    catch(Exception ignored){}
                    if(q.length()==0||label.toLowerCase().contains(q)
                        ||ai.packageName.toLowerCase().contains(q)) shown.add(ai);
                }
                count.setText("共 "+shown.size()+" 个 · 点右侧安装到电视");
                adapter.notifyDataSetChanged();
            }
            public void afterTextChanged(android.text.Editable s){}});
        dlg.show();
        new Thread(new Runnable(){public void run(){
            try{
                List<android.content.pm.ApplicationInfo> list=
                    getPackageManager().getInstalledApplications(0);
                final List<android.content.pm.ApplicationInfo> user=
                    new ArrayList<android.content.pm.ApplicationInfo>();
                for(android.content.pm.ApplicationInfo ai:list){
                    if((ai.flags&android.content.pm.ApplicationInfo.FLAG_SYSTEM)!=0) continue;
                    if(ai.packageName.equals(getPackageName())) continue;
                    user.add(ai);
                }
                Collections.sort(user,new Comparator<android.content.pm.ApplicationInfo>(){
                    public int compare(android.content.pm.ApplicationInfo a,
                                       android.content.pm.ApplicationInfo b){
                        String la="",lb="";
                        try{la=String.valueOf(a.loadLabel(getPackageManager()));}catch(Exception ignored){}
                        try{lb=String.valueOf(b.loadLabel(getPackageManager()));}catch(Exception ignored){}
                        return la.compareToIgnoreCase(lb);}});
                handler.post(new Runnable(){public void run(){
                    all.clear(); all.addAll(user); shown.clear(); shown.addAll(user);
                    count.setText("共 "+user.size()+" 个 · 点右侧安装到电视");
                    adapter.notifyDataSetChanged();}});
            }catch(Exception e){
                handler.post(new Runnable(){public void run(){count.setText("读取失败："+e);}});
            }
        }}).start();
    }
    private void installLocalApp(final android.content.pm.ApplicationInfo ai){
        if(!adbReadyForInstall())return;
        if(localAppsDlg!=null&&localAppsDlg.isShowing())localAppsDlg.dismiss();
        String label=ai.packageName;
        try{label=String.valueOf(ai.loadLabel(getPackageManager()));}catch(Exception ignored){}
        final String name=label;
        showPage(1);
        append("[本机应用] 安装 "+name+" ("+ai.packageName+") 到电视…\n");
        if(ai.splitSourceDirs!=null&&ai.splitSourceDirs.length>0)
            append("[本机应用] 该应用是分包（split APK），只装主包可能装不上/打不开\n");
        new Thread(new Runnable(){public void run(){
            try{
                File f=new File(ai.sourceDir);
                installFromStream(new FileInputStream(f),ai.packageName+".apk",f.length());
            }catch(Exception e){append("[本机应用安装失败] "+e+"\n");}
        }}).start();
    }

    /** Idempotent read command with retry: a mid-stream abort marks the
        link dead, the next exec reconnects and resends the read. */
    private String execRetry(String cmd) throws Exception{
        Exception last=null;
        for(int i=0;i<3;i++){
            try{ return adb.exec(cmd); }
            catch(Exception e){ last=e; Thread.sleep(600L*(i+1)); }
        }
        throw last;
    }
    private static long parseFirstLong(String out){
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("(\\d+)").matcher(out==null?"":out);
        return m.find()?Long.parseLong(m.group(1)):-1;
    }
    /** Pull a box file as bytes via chunked base64 (1500 lines ≈ 114KB per
        ADB stream). Whole-file base64 in one stream was the bad base-64 /
        disconnect source: stderr text polluted the payload and one abort
        lost everything. Here stderr is separated, each chunk is validated
        and retried on its own, and the total size is verified. */
    private byte[] fetchFileBytes(String remote,String tmpB64) throws Exception{
        String q="'"+remote.replace("'","'\\''")+"'";
        long size=parseFirstLong(execRetry("wc -c < "+q+" 2>/dev/null"));
        if(size<0) throw new IOException("盒子上读不到文件 "+remote);
        if(size>64L*1024*1024) throw new IOException("文件太大（"+(size/1024/1024)+"MB）");
        execRetry("base64 "+q+" > "+tmpB64+" 2>/dev/null || cat "+q+" | base64 > "+tmpB64+" 2>/dev/null");
        long lines=parseFirstLong(execRetry("wc -l < "+tmpB64+" 2>/dev/null"));
        if(lines<=0) throw new IOException("盒子 base64 转换失败（可能没有 base64 命令）");
        ByteArrayOutputStream bos=new ByteArrayOutputStream((int)Math.min(size,1<<24));
        for(long a=1;a<=lines;a+=1500){
            long b=Math.min(a+1499,lines);
            String out=execRetry("sed -n '"+a+","+b+"p' "+tmpB64+" 2>/dev/null");
            String b64=out.replaceAll("\\s","");
            if(!b64.matches("[A-Za-z0-9+/=]+")||b64.length()%4!=0)
                throw new IOException("base64 分段损坏（行 "+a+"-"+b+"，长 "+b64.length()+"）");
            byte[] part=android.util.Base64.decode(b64,android.util.Base64.DEFAULT);
            bos.write(part,0,part.length);
        }
        byte[] data=bos.toByteArray();
        if(data.length!=size)
            throw new IOException("拉取大小对不上：应 "+size+" 字节，实得 "+data.length+"，请重试");
        return data;
    }
    private byte[] fetchPng() throws Exception{
        String cap=execRetry("screencap -p /data/local/tmp/nettool_shot.png 2>&1; echo __cap_done__");
        byte[] png;
        try{ png=fetchFileBytes("/data/local/tmp/nettool_shot.png","/data/local/tmp/nettool_shot.b64"); }
        catch(IOException e){
            throw new IOException(e.getMessage()+"；screencap 输出："+cap.trim().replace("\n"," | "));
        }
        if(png.length<100||(png[0]&0xff)!=0x89||png[1]!='P'||png[2]!='N'||png[3]!='G')
            throw new IOException("截图不是有效 PNG（"+png.length+" 字节），盒子可能不支持 screencap");
        return png;
    }
    // ---- screenshot ----
    private void screenshotDialog(){
        new AlertDialog.Builder(this).setTitle("截图")
        .setMessage(connStatusText()+"\n\n截取电视当前画面，预览后可保存到相册或分享，排查问题发截图方便。盒子需支持 screencap。")
        .setPositiveButton("开始截图",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){screenshot();}})
        .setNegativeButton("关闭",null).show();
    }
    private void screenshot(){
        if(!adbReady())return;
        append("[截图] 截取中…\n");
        new Thread(new Runnable(){public void run(){
            try{
                final byte[] png=fetchPng();
                final Bitmap bmp=BitmapFactory.decodeByteArray(png,0,png.length);
                if(bmp==null) throw new IOException("截图数据解析失败");
                handler.post(new Runnable(){public void run(){
                    if(isFinishing()||isDestroyed())return; showScreenshot(bmp,png); }});
            }catch(Exception e){append("[截图失败] "+e+"\n");}
        }}).start();
    }
    private void showScreenshot(final Bitmap bmp,final byte[] png){
        ImageView iv=new ImageView(this); iv.setImageBitmap(bmp);
        iv.setAdjustViewBounds(true); iv.setMaxHeight(dp(420));
        new AlertDialog.Builder(this).setTitle("盒子截图 "+bmp.getWidth()+"x"+bmp.getHeight())
        .setView(iv)
        .setPositiveButton("保存到相册",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){ saveScreenshot(png); }})
        .setNeutralButton("分享",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                try{
                    File dir=new File(getCacheDir(),"scripts"); dir.mkdirs();
                    File f=new File(dir,"nettool_shot.png");
                    FileOutputStream o=new FileOutputStream(f); o.write(png); o.close();
                    Uri uri=Uri.parse("content://"+ScriptProvider.AUTHORITY+"/nettool_shot.png");
                    Intent i=new Intent(Intent.ACTION_SEND); i.setType("image/png");
                    i.putExtra(Intent.EXTRA_STREAM,uri);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i,"分享截图"));
                }catch(Exception e){append("[分享失败] "+e+"\n");}
            }})
        .setNegativeButton("关闭",null).show();
    }
    private boolean saveScreenshot(byte[] png){
        try{
            String name="nettool_"+System.currentTimeMillis()+".png";
            ContentValues cv=new ContentValues();
            cv.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,name);
            cv.put(android.provider.MediaStore.Images.Media.MIME_TYPE,"image/png");
            if(Build.VERSION.SDK_INT>=29)
                cv.put("relative_path","Pictures/盒子管家");
            Uri uri=getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,cv);
            OutputStream o=getContentResolver().openOutputStream(uri);
            o.write(png); o.close();
            append("[截图已保存到相册] "+name+"\n");
            return true;
        }catch(Exception e){append("[保存截图失败] "+e+"\n"); return false;}
    }
    // ---- LAN scan ----
    private String localPrefix(){
        String pref=prefs.getString("scan_prefix","").trim();
        if(pref.length()>0) return pref.endsWith(".")?pref:pref+".";
        String ip=ipEt.getText().toString().trim();
        String[] parts=ip.split("\\.");
        if(parts.length==4&&parts[3].length()>0) return parts[0]+"."+parts[1]+"."+parts[2]+".";
        try{
            Enumeration<java.net.NetworkInterface> en=java.net.NetworkInterface.getNetworkInterfaces();
            while(en.hasMoreElements()){
                Enumeration<java.net.InetAddress> addrs=en.nextElement().getInetAddresses();
                while(addrs.hasMoreElements()){
                    java.net.InetAddress a=addrs.nextElement();
                    if(a instanceof java.net.Inet4Address&&!a.isLoopbackAddress()){
                        String h=a.getHostAddress();
                        return h.substring(0,h.lastIndexOf('.')+1);
                    }
                }
            }
        }catch(Exception ignored){}
        return "192.168.1.";
    }
    private boolean vpnActive(){
        try{
            ConnectivityManager cm=(ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
            if(cm!=null){
                for(Network n:cm.getAllNetworks()){
                    NetworkCapabilities c=cm.getNetworkCapabilities(n);
                    if(c!=null&&c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true;
                }
            }
        }catch(Exception ignored){}
        try{
            Enumeration<java.net.NetworkInterface> en=java.net.NetworkInterface.getNetworkInterfaces();
            while(en.hasMoreElements()){
                String nm=en.nextElement().getName().toLowerCase(Locale.US);
                if(nm.startsWith("tun")||nm.startsWith("ppp")||nm.contains("vpn")) return true;
            }
        }catch(Exception ignored){}
        return false;
    }
    private String localIpsText(){
        StringBuilder sb=new StringBuilder();
        try{
            Enumeration<java.net.NetworkInterface> en=java.net.NetworkInterface.getNetworkInterfaces();
            while(en.hasMoreElements()){
                java.net.NetworkInterface ni=en.nextElement();
                Enumeration<java.net.InetAddress> addrs=ni.getInetAddresses();
                while(addrs.hasMoreElements()){
                    java.net.InetAddress a=addrs.nextElement();
                    if(a instanceof java.net.Inet4Address&&!a.isLoopbackAddress()){
                        if(sb.length()>0)sb.append("，");
                        sb.append(ni.getName()).append(" ").append(a.getHostAddress());
                    }
                }
            }
        }catch(Exception ignored){}
        return sb.length()>0?sb.toString():"（未读到）";
    }
    private volatile int scanGen=0;
    private void scanDialog(){
        final String prefix=localPrefix();
        final int gen=++scanGen;
        final int[] ports={5555,3000,23,2323};
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12),dp(8),dp(12),dp(8));
        final TextView prog=tv("扫描 "+prefix+"1-254 的 5555/3000/23/2323…",12,false);
        prog.setTextColor(MUTED); box.addView(prog);
        if(vpnActive()){
            TextView warn=tv("检测到 VPN/代理在运行：扫描可能被拦截或假连接。建议关 VPN，或在代理里开局域网直连/分流后再扫。结果已按回显验证，假连接不会列出。",12,true);
            warn.setTextColor(RED); box.addView(warn);
        }
        final ArrayAdapter<String> adapter=new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,new ArrayList<String>());
        final List<String[]> hits=Collections.synchronizedList(new ArrayList<String[]>());
        ListView lv=new ListView(this); lv.setAdapter(adapter);
        box.addView(lv,new LinearLayout.LayoutParams(-1,dp(320)));
        final AlertDialog dlg=new AlertDialog.Builder(this).setTitle("扫描 IP 找盒子（"+prefix+"0/24）")
            .setView(box).setNegativeButton("关闭",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){scanGen++;}}).create();
        dlg.setOnCancelListener(new DialogInterface.OnCancelListener(){
            public void onCancel(DialogInterface d){scanGen++;}});
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener(){
            public void onItemClick(AdapterView<?> parent,View v,int pos,long id){
                String[] h=hits.get(pos); String ip=h[0]; int port=Integer.parseInt(h[1]);
                ipEt.setText(ip);
                if(port==5555){ setMode(true); portEt.setText("5555"); }
                else{ setMode(false); portEt.setText(String.valueOf(port)); }
                saveHistory(ip); dlg.dismiss(); showPage(1);
                append("[扫描] 已填 "+ip+":"+port+"（"+h[2]+"），点连接\n");
            }});
        dlg.show();
        new Thread(new Runnable(){public void run(){
            java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(64);
            final List<java.util.concurrent.Future<?>> futs=new ArrayList<java.util.concurrent.Future<?>>();
            for(int i=1;i<255;i++){
                final String ip=prefix+i;
                for(final int port:ports){
                    futs.add(pool.submit(new Runnable(){public void run(){
                        if(gen!=scanGen) return;
                        java.net.Socket sk=new java.net.Socket();
                        boolean open=false;
                        try{ sk.connect(new java.net.InetSocketAddress(ip,port),320); open=true; }
                        catch(Exception ignored){} finally{try{sk.close();}catch(Exception ignored){}}
                        if(!open||gen!=scanGen) return;
                        // verify with banner/handshake: bare TCP via VPN TUN is not trusted
                        PortProbe.Result r=PortProbe.probeOne(ip,port);
                        if(r.kind==PortProbe.Kind.CLOSED||r.kind==PortProbe.Kind.SILENT) return;
                        final String label=(port==5555?"调试通道 ":"唤醒/服务 ")+port+" · "+r.label()
                            +(r.banner.length()>0?" 「"+r.banner+"」":"");
                        handler.post(new Runnable(){public void run(){
                            if(gen!=scanGen) return;
                            hits.add(new String[]{ip,String.valueOf(port),label});
                            adapter.add(ip+"  "+label); adapter.notifyDataSetChanged();
                            prog.setText("已找到 "+adapter.getCount()+" 个服务，点选填入（扫描中…）");}});
                    }}));
                }
            }
            for(java.util.concurrent.Future<?> f:futs){try{f.get();}catch(Exception ignored){}}
            pool.shutdown();
            handler.post(new Runnable(){public void run(){
                if(gen!=scanGen) return;
                prog.setText(adapter.getCount()>0?"扫描完成，找到 "+adapter.getCount()+" 个服务，点选填入"
                    :"没扫到有回显的 5555/3000/23/2323。确认盒子开机、手机与盒子同一 Wi-Fi、关 VPN/代理后再扫");}});
        }}).start();
    }
    // ---- diagnostic report ----
    private void diagnosticReport(){
        final String ip=ipEt.getText().toString().trim();
        final String port=portEt.getText().toString().trim();
        final String mode=adbMode?"调试通道":"唤醒通道";
        final String status=statusTv==null?"":statusTv.getText().toString();
        final String note=noteTv!=null&&noteTv.getVisibility()==View.VISIBLE?noteTv.getText().toString():"";
        toast("生成诊断报告中…");
        append("[诊断报告] 生成中（探测 "+ip+" 常见端口）…\n");
        new Thread(new Runnable(){public void run(){
            StringBuilder sb=new StringBuilder();
            sb.append("盒子管家 诊断报告\n");
            sb.append("时间: ").append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",Locale.US).format(new Date())).append("\n");
            sb.append("盒子管家: v").append(appVersion()).append(" (").append(appVersionCode()).append(")\n");
            sb.append("手机: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
              .append(" Android ").append(Build.VERSION.RELEASE).append(" SDK ").append(Build.VERSION.SDK_INT).append("\n");
            sb.append("手机 IP: ").append(localIpsText()).append("\n");
            boolean vpn=vpnActive();
            sb.append("VPN/代理: ").append(vpn?"检测到在运行（可能拦截局域网连接，建议关 VPN 或开局域网直连分流）":"未检测到").append("\n");
            sb.append("目标: ").append(ip).append(":").append(port).append(" 模式 ").append(mode);
            if(note.length()>0) sb.append(" ").append(note);
            sb.append("\n连接状态: ").append(status).append("\n");
            sb.append("调试通道: ").append(isAdbConnected()?"已连接":"未连接")
              .append(" 唤醒通道: ").append(telnet!=null&&telnet.isConnected()?"已连接":"未连接").append("\n");
            if(ip.length()>0&&!ip.endsWith(".")){
                sb.append("\n端口探测（有回显才算真服务）:\n");
                List<PortProbe.Result> all=PortProbe.scan(ip,PortProbe.parsePorts("23,3000,2323,5555,8080"),null);
                boolean any=false;
                for(PortProbe.Result r:all){ sb.append("  ").append(r.line()).append("\n");
                    if(r.kind!=PortProbe.Kind.CLOSED&&r.kind!=PortProbe.Kind.SILENT) any=true; }
                if(!any) sb.append("结论: 目标端口都无回显。查盒子是否开机、IP 是否变了、手机与盒子是否同一 Wi-Fi")
                    .append(vpn?"、先关 VPN/代理再试":"").append("。\n");
            }else sb.append("\n端口探测: 未填完整目标 IP，跳过。\n");
            if(isAdbConnected()){
                try{
                    String out=adb.exec("echo 型号: $(getprop ro.product.model); echo 品牌: $(getprop ro.product.brand);"
                        +" echo Android: $(getprop ro.build.version.release) SDK $(getprop ro.build.version.sdk);"
                        +" echo CPU: $(getprop ro.product.cpu.abi); wm size; df -h /data 2>/dev/null | tail -1");
                    sb.append("\n盒子信息:\n").append(out.trim()).append("\n");
                }catch(Exception e){ sb.append("\n盒子信息读取失败: ").append(e).append("\n"); }
            }
            final String report=sb.toString();
            handler.post(new Runnable(){public void run(){
                if(isFinishing()||isDestroyed())return;
                append("[诊断报告已生成]\n"+report+"\n");
                TextView t=new TextView(MainActivity.this); t.setText(report);
                t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,12);
                t.setTypeface(android.graphics.Typeface.MONOSPACE); t.setTextIsSelectable(true);
                t.setPadding(dp(14),dp(10),dp(14),dp(10));
                ScrollView sv=new ScrollView(MainActivity.this); sv.addView(t);
                new AlertDialog.Builder(MainActivity.this).setTitle("诊断报告").setView(sv)
                .setPositiveButton("复制",new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface d,int w){
                        android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                        if(cm!=null)cm.setPrimaryClip(ClipData.newPlainText("盒子管家诊断报告",report));
                        toast("已复制");}})
                .setNeutralButton("分享",new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface d,int w){
                        Intent i=new Intent(Intent.ACTION_SEND); i.setType("text/plain");
                        i.putExtra(Intent.EXTRA_SUBJECT,"盒子管家 诊断报告");
                        i.putExtra(Intent.EXTRA_TEXT,report);
                        try{startActivity(Intent.createChooser(i,"分享诊断报告"));}
                        catch(Exception e){append("[分享失败] "+e+"\n");}}})
                .setNegativeButton("关闭",null).show();
            }});
        }}).start();
    }
    // ---- device summary / reboot ----
    private void deviceSummaryDialog(){
        new AlertDialog.Builder(this).setTitle("设备摘要")
        .setMessage(connStatusText()+"\n\n一页看全电视型号、品牌、Android 版本、CPU、分辨率、存储和内存。")
        .setPositiveButton("读取摘要",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){deviceSummary();}})
        .setNegativeButton("关闭",null).show();
    }
    private void deviceSummary(){
        if(!adbReady())return;
        append("[设备摘要] 读取中…\n");
        new Thread(new Runnable(){public void run(){
            try{
                String cmd="echo 型号: $(getprop ro.product.model); echo 品牌: $(getprop ro.product.brand);"
                    +" echo Android: $(getprop ro.build.version.release) \\(SDK $(getprop ro.build.version.sdk)\\);"
                    +" echo CPU: $(getprop ro.product.cpu.abi); echo 序列号: $(getprop ro.serialno);"
                    +" wm size; wm density; echo ---存储---; df -h /data /sdcard 2>/dev/null; echo ---内存---; free -m 2>/dev/null | head -2";
                final String out=adb.exec(cmd);
                append("[设备摘要]\n"+out+"\n");
                handler.post(new Runnable(){public void run(){
                    if(isFinishing()||isDestroyed())return;
                    new AlertDialog.Builder(MainActivity.this).setTitle("设备摘要")
                    .setMessage(out.trim()).setPositiveButton("好",null).show();}});
            }catch(Exception e){append("[设备摘要失败] "+e+"\n");}
        }}).start();
    }
    private void rebootDialog(){
        new AlertDialog.Builder(this).setTitle("重启盒子"+"\n"+connStatusText())
        .setItems(new String[]{"正常重启","重启到 recovery","重启到 bootloader"},
        new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,final int w){
            final String cmd=w==0?"reboot":w==1?"reboot recovery":"reboot bootloader";
            new AlertDialog.Builder(MainActivity.this).setTitle("确认执行 "+cmd+"？")
            .setPositiveButton("执行",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface dd,int ww){ shellAsync(cmd,cmd); }})
            .setNegativeButton("取消",null).show();
        }}).show();
    }
    // ---- files push/pull ----
    private void filesDialog(){
        new AlertDialog.Builder(this).setTitle("文件互传（经 调试通道）"+"\n"+connStatusText())
        .setItems(new String[]{"推送手机文件到盒子","从盒子拉取文件到手机","浏览盒子目录"},
        new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,int w){
            if(w==0) pushFileDialog(); else if(w==1) pullFileDialog(); else browseDialog();
        }}).show();
    }
    private void pushFileDialog(){
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12),dp(8),dp(12),dp(8));
        box.addView(connStatusView(),margins(new LinearLayout.LayoutParams(-1,-2),0,8));
        final EditText dirEt=new EditText(this);
        dirEt.setText(prefs.getString("push_dir","/sdcard/Download/"));
        dirEt.setHint("盒子目标目录"); dirEt.setSingleLine(true);
        box.addView(dirEt);
        new AlertDialog.Builder(this).setTitle("推送到盒子目录").setView(box)
        .setPositiveButton("选文件",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                if(!adbReady())return;
                pushDestDir=dirEt.getText().toString().trim();
                if(!pushDestDir.endsWith("/"))pushDestDir+="/";
                prefs.edit().putString("push_dir",pushDestDir).apply();
                Intent i=new Intent(Intent.ACTION_GET_CONTENT); i.setType("*/*");
                i.addCategory(Intent.CATEGORY_OPENABLE);
                try{startActivityForResult(i,45);}catch(Exception e){append("[无文件选择器] "+e+"\n");}
            }})
        .setNegativeButton("取消",null).show();
    }
    private void pushPickedFile(final Uri uri){
        final String name=displayName(uri);
        append("[推送] "+name+" -> "+pushDestDir+"\n");
        new Thread(new Runnable(){public void run(){
            try{
                long sz=querySize(uri);
                InputStream in=getContentResolver().openInputStream(uri);
                adb.push(in,pushDestDir+name,sz);
                String remote=pushDestDir+name;
                long got=-1;
                try{ got=parseFirstLong(adb.exec("wc -c < '"+remote.replace("'","'\\''")+"' 2>/dev/null")); }catch(Exception ignored){}
                if(sz>0&&got>=0&&got!=sz) append("[推送大小对不上] 应 "+sz+" 字节，盒子上 "+got+" 字节，请重试\n");
                else append("[推送完成] "+remote+(got>=0?" ("+(got/1024)+"KB，已校验)":"")+"\n");
                toast("推送完成："+name);
            }catch(Exception e){append("[推送失败] "+e+"\n");}
        }}).start();
    }
    private void pullFileDialog(){
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12),dp(8),dp(12),dp(8));
        box.addView(connStatusView(),margins(new LinearLayout.LayoutParams(-1,-2),0,8));
        final EditText pathEt=new EditText(this);
        pathEt.setText(prefs.getString("pull_path","/sdcard/Download/"));
        pathEt.setHint("盒子文件完整路径"); pathEt.setSingleLine(true);
        box.addView(pathEt);
        new AlertDialog.Builder(this).setTitle("从盒子拉取文件（建议 20MB 内）").setView(box)
        .setPositiveButton("拉取",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                if(!adbReady())return;
                final String path=pathEt.getText().toString().trim();
                prefs.edit().putString("pull_path",path).apply();
                append("[拉取] "+path+" …\n");
                new Thread(new Runnable(){public void run(){
                    try{
                        pendingPull=fetchFileBytes(path,"/data/local/tmp/nettool_pull.b64");
                        if(pendingPull.length==0) throw new IOException("文件为空或不存在");
                        pendingPullName=path.substring(path.lastIndexOf('/')+1);
                        append("[拉取完成] "+pendingPullName+" ("+(pendingPull.length/1024)+"KB)，选保存位置\n");
                        handler.post(new Runnable(){public void run(){
                            if(isFinishing()||isDestroyed())return;
                            Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
                            i.putExtra(Intent.EXTRA_TITLE,pendingPullName);
                            try{startActivityForResult(i,46);}
                            catch(Exception e){append("[无文件选择器] "+e+"\n");}}});
                    }catch(Exception e){append("[拉取失败] "+e+"\n");}
                }}).start();
            }})
        .setNegativeButton("取消",null).show();
    }
    private void browseDialog(){
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12),dp(8),dp(12),dp(8));
        box.addView(connStatusView(),margins(new LinearLayout.LayoutParams(-1,-2),0,8));
        final EditText dirEt=new EditText(this);
        dirEt.setText(prefs.getString("browse_dir","/sdcard/"));
        dirEt.setSingleLine(true);
        box.addView(dirEt);
        new AlertDialog.Builder(this).setTitle("浏览盒子目录").setView(box)
        .setPositiveButton("列目录",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                if(!adbReady())return;
                final String dir=dirEt.getText().toString().trim();
                prefs.edit().putString("browse_dir",dir).apply();
                shellAsync("ls -la '"+dir.replace("'","'\\''")+"'","目录 "+dir);
                showPage(1);
            }})
        .setNegativeButton("取消",null).show();
    }
    // ---- system log / slim / restore / autostart / guard / emergency / channel test ----
    private List<String> parsePkgs(String out){
        List<String> list=new ArrayList<String>();
        for(String line:out.split("\n")){ line=line.trim();
            if(line.startsWith("package:")){ String p=line.substring(8).trim();
                int sp=p.indexOf(' '); if(sp>0)p=p.substring(0,sp);
                int eq=p.lastIndexOf('='); if(eq>0)p=p.substring(eq+1);
                if(p.length()>0&&!list.contains(p))list.add(p); } }
        Collections.sort(list); return list;
    }
    private boolean corePkg(String p){
        return p.equals("android")||p.startsWith("com.android.systemui")
            ||p.equals("com.android.settings")||p.startsWith("com.android.packageinstaller")
            ||p.equals("com.google.android.packageinstaller")||p.equals("com.android.phone")
            ||p.equals("com.android.shell")||p.equals("com.android.providers.settings")
            ||p.equals("com.android.inputmethod.latin")||p.contains("inputmethod");
    }
    private void showTextDialog(final String title,final String text){
        final TextView t=new TextView(this); t.setText(text.length()>0?text:"（无输出）");
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,12);
        t.setTypeface(android.graphics.Typeface.MONOSPACE); t.setTextIsSelectable(true);
        t.setPadding(dp(14),dp(10),dp(14),dp(10));
        ScrollView sv=new ScrollView(this); sv.addView(t);
        new AlertDialog.Builder(this).setTitle(title).setView(sv)
        .setPositiveButton("分享",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                Intent i=new Intent(Intent.ACTION_SEND); i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT,title); i.putExtra(Intent.EXTRA_TEXT,text);
                try{startActivity(Intent.createChooser(i,"分享"));}catch(Exception e){append("[分享失败] "+e+"\n");}
            }})
        .setNegativeButton("关闭",null).show();
    }
    private void systemLogDialog(){
        new AlertDialog.Builder(this).setTitle("系统日志 logcat"+"\n"+connStatusText())
        .setItems(new String[]{"最近 200 行","最近 500 行","只看错误（*:E）最近 300 行","清空日志缓冲"},
        new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,final int w){
            if(!adbReady())return;
            if(w==3){ shellAsync("logcat -c","清空日志"); return; }
            final String cmd=w==0?"logcat -d -t 200":w==1?"logcat -d -t 500":"logcat -d -t 300 *:E";
            append("[系统日志] 读取中…\n");
            new Thread(new Runnable(){public void run(){
                try{ final String out=adb.exec(cmd);
                    append("[系统日志] "+out.split("\n").length+" 行\n");
                    handler.post(new Runnable(){public void run(){
                        if(isFinishing()||isDestroyed())return;
                        showTextDialog("系统日志",out.trim());}});
                }catch(Exception e){append("[系统日志失败] "+e+"\n");}
            }}).start();
        }}).show();
    }
    
    private void slimDialog(){
        new AlertDialog.Builder(this).setTitle("电视精简")
        .setMessage(connStatusText()+"\n\n"+"识别盒子预装应用，勾选后批量处理。\n\n· 冻结（推荐）：停用不删除，随时可解冻恢复，不影响系统分区。\n· 卸载：pm uninstall --user 0，预装包还在系统分区，可在「恢复已卸载」一键装回。\n· 系统核心包（设置/输入法/桌面等）会自动跳过。\n\n建议先冻结试用几天，没问题再考虑卸载。广告/推广类预装优先精简。")
        .setPositiveButton("开始",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){slimDialogRun();}})
        .setNegativeButton("取消",null).show();
    }
    private void slimDialogRun(){
        if(!adbReady())return;
        append("[电视精简] 读取预装应用…\n");
        new Thread(new Runnable(){public void run(){
            try{
                final List<String> pkgs=parsePkgs(adb.exec("pm list packages -s"));
                handler.post(new Runnable(){public void run(){ slimPick(pkgs); }});
            }catch(Exception e){append("[电视精简失败] "+e+"\n");}
        }}).start();
    }
    private void slimPick(final List<String> pkgs){
        if(pkgs.isEmpty()){append("[电视精简] 没读到系统应用\n");return;}
        final String[] arr=pkgs.toArray(new String[0]);
        final boolean[] checked=new boolean[arr.length];
        new AlertDialog.Builder(this).setTitle("电视精简：勾选预装应用（"+arr.length+" 个）")
        .setMultiChoiceItems(arr,checked,new DialogInterface.OnMultiChoiceClickListener(){
            public void onClick(DialogInterface d,int w,boolean c){checked[w]=c;}})
        .setPositiveButton("下一步",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                final List<String> sel=new ArrayList<String>();
                for(int i=0;i<arr.length;i++) if(checked[i]) sel.add(arr[i]);
                if(sel.isEmpty()){append("[电视精简] 没勾选\n");return;}
                new AlertDialog.Builder(MainActivity.this).setTitle("精简 "+sel.size()+" 个应用")
                .setMessage(sel.toString()+"\n\n冻结：停用不删，随时解冻（推荐）。\n卸载：pm uninstall --user 0，预装包还在系统分区，可在「恢复已卸载」装回。\n系统核心包会自动跳过。")
                .setPositiveButton("冻结（推荐）",new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface dd,int ww){slimRun(sel,false);}})
                .setNeutralButton("卸载",new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface dd,int ww){
                        new AlertDialog.Builder(MainActivity.this).setTitle("确认卸载 "+sel.size()+" 个？")
                        .setMessage("卸载后可在「恢复已卸载」装回。别卸桌面/输入法/设置。")
                        .setPositiveButton("确认卸载",new DialogInterface.OnClickListener(){
                            public void onClick(DialogInterface ddd,int www){slimRun(sel,true);}})
                        .setNegativeButton("取消",null).show();}})
                .setNegativeButton("取消",null).show();
            }})
        .setNegativeButton("取消",null).show();
    }
    private void slimRun(final List<String> sel,final boolean uninstall){
        new Thread(new Runnable(){public void run(){
            StringBuilder rec=new StringBuilder(prefs.getString("slimmed",""));
            for(String p:sel){
                if(corePkg(p)){append("[精简跳过核心包] "+p+"\n");continue;}
                try{
                    String out=adb.exec(uninstall?"pm uninstall --user 0 "+p:"pm disable-user --user 0 "+p);
                    append("[精简"+(uninstall?"卸载":"冻结")+"] "+p+" "+out.trim()+"\n");
                    if(("\n"+rec).indexOf("\n"+p+"\n")<0) rec.append(p).append("\n");
                }catch(Exception e){append("[精简失败] "+p+" "+e+"\n");}
            }
            prefs.edit().putString("slimmed",rec.toString()).apply();
            append("[电视精简完成] 恢复入口：工具页「恢复已卸载」\n");
        }}).start();
    }
    
    private void restoreDialog(){
        new AlertDialog.Builder(this).setTitle("恢复已卸载")
        .setMessage(connStatusText()+"\n\n"+"这里记录着用「电视精简」和「桌面应急」处理过的应用。删错了或电视少了功能，勾选后点恢复就能装回（install-existing + 启用）。系统不让恢复的会提示失败，不影响其他应用。")
        .setPositiveButton("开始",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){restoreDialogRun();}})
        .setNegativeButton("取消",null).show();
    }
    private void restoreDialogRun(){
        if(!adbReady())return;
        append("[恢复已卸载] 查找可恢复应用…\n");
        new Thread(new Runnable(){public void run(){
            try{
                List<String> all=parsePkgs(adb.exec("pm list packages -u"));
                List<String> installed=parsePkgs(adb.exec("pm list packages"));
                final List<String> cand=new ArrayList<String>();
                for(String p:all) if(!installed.contains(p)) cand.add(p);
                for(String p:prefs.getString("slimmed","").split("\n"))
                    if(p.trim().length()>0&&!cand.contains(p.trim())) cand.add(p.trim());
                Collections.sort(cand);
                handler.post(new Runnable(){public void run(){
                    if(cand.isEmpty()){append("[恢复已卸载] 没有可恢复的应用\n");return;}
                    final String[] arr=cand.toArray(new String[0]);
                    final boolean[] checked=new boolean[arr.length];
                    new AlertDialog.Builder(MainActivity.this).setTitle("恢复已卸载：勾选要装回的")
                    .setMultiChoiceItems(arr,checked,new DialogInterface.OnMultiChoiceClickListener(){
                        public void onClick(DialogInterface d,int w,boolean c){checked[w]=c;}})
                    .setPositiveButton("恢复",new DialogInterface.OnClickListener(){
                        public void onClick(DialogInterface d,int w){
                            final List<String> sel=new ArrayList<String>();
                            for(int i=0;i<arr.length;i++) if(checked[i]) sel.add(arr[i]);
                            if(sel.isEmpty())return;
                            new Thread(new Runnable(){public void run(){
                                for(String p:sel){
                                    try{
                                        String out=adb.exec("cmd package install-existing "+p
                                            +" 2>&1; pm install-existing "+p+" 2>&1; pm enable "+p+" 2>&1");
                                        append("[恢复] "+p+" "+out.trim().replace("\n"," | ")+"\n");
                                    }catch(Exception e){append("[恢复失败] "+p+" "+e+"\n");}
                                }
                                append("[恢复完成] 回应用页刷新确认\n");
                            }}).start();
                        }})
                    .setNegativeButton("取消",null).show();
                }});
            }catch(Exception e){append("[恢复已卸载失败] "+e+"\n");}
        }}).start();
    }
    private List<String> homeComponents(){
        List<String> comps=new ArrayList<String>();
        try{
            String out=adb.execTimeout("cmd package query-activities --components -a android.intent.action.MAIN -c android.intent.category.HOME 2>&1",12000);
            java.util.regex.Matcher m=java.util.regex.Pattern
                .compile("([a-zA-Z][\\w.]+)/([\\w.$]+)").matcher(out);
            while(m.find()){ String c=m.group(1)+"/"+m.group(2);
                if(!comps.contains(c)) comps.add(c); }
        }catch(Exception ignored){}
        return comps;
    }
    private String compPkg(String comp){ int i=comp.indexOf('/'); return i>0?comp.substring(0,i):comp; }
    private volatile boolean guardBusy=false;
    private String lastGuardLog="";
    private void guardLog(String msg){
        // Patrol runs every 6s; identical failures must not flood the
        // terminal (each append posts scroll work to the main thread).
        if(msg.equals(lastGuardLog)) return;
        lastGuardLog=msg; append(msg);
    }
    private final Runnable guardTick=new Runnable(){public void run(){
        if(!guardOn)return;
        // Single-flight: the old code spawned a thread every 6s no matter
        // what; one stuck dumpsys held the ADB lock and every queued
        // patrol + tap piled up behind it, so the guard page (and the
        // whole app) looked unresponsive. Skip while a patrol or any
        // other ADB op is running, and schedule the next patrol only
        // after this one finishes.
        if(guardBusy||(adb!=null&&adb.isBusy())){
            handler.postDelayed(this,6000); return;
        }
        guardBusy=true;
        new Thread(new Runnable(){public void run(){
            try{
                if(adb==null||!(adb.connected||adb.host()!=null)){
                    guardLog("[桌面守护] 调试通道 未连接，守护暂停\n"); return;
                }
                String focus=adb.execTimeout(
                    "dumpsys window windows 2>/dev/null | grep -m1 mCurrentFocus",8000);
                // Empty focus = this box's dumpsys format is unreadable;
                // pulling then would yank the user home every 6 seconds.
                if(focus.trim().length()==0){
                    guardLog("[桌面守护] 读不到前台窗口，本轮不拉起（盒子 dumpsys 格式不同）\n");
                }else if(guardPkg.length()>0&&!focus.contains(guardPkg)){
                    String cmd=guardComp.contains("/")
                        ? "am start -n "+guardComp+" 2>&1"
                        : "monkey -p "+guardPkg+" -c android.intent.category.LAUNCHER 1 2>&1";
                    String out=adb.execTimeout(cmd,8000);
                    lastGuardLog="";
                    append("[桌面守护] 当前不是 "+labelOf(guardPkg)+"，已拉起 "+out.trim()+"\n");
                }else lastGuardLog="";
            }catch(Exception e){
                guardLog("[桌面守护] 检查失败（下轮重试）："+e+"\n");
            }finally{
                guardBusy=false;
                if(guardOn) handler.postDelayed(guardTick,6000);
            }
        }}).start();
    }};
    private void desktopGuardDialog(){
        if(guardOn){desktopGuardDialogRun();return;}
        new AlertDialog.Builder(this).setTitle("桌面守护")
        .setMessage(connStatusText()+"\n\n"+"原厂桌面老抢占主页时用：选一个已装桌面，盒子管家 每 6 秒经 调试通道 检查前台，不在就自动拉回。\n\n· 盒子上不常驻，手机要保持 盒子管家 打开并连着盒子。\n· 守护版桌面（HaloTV/Aerial 守护版）自带守护，装了可不用这里。\n· 先在「安装 TV 桌面」装好并设为默认，守护效果最好。")
        .setPositiveButton("开始",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){desktopGuardDialogRun();}})
        .setNegativeButton("取消",null).show();
    }
    private void desktopGuardDialogRun(){
        if(guardOn){
            new AlertDialog.Builder(this).setTitle("桌面守护运行中")
            .setMessage("守护桌面："+guardPkg+"\n每 6 秒经 调试通道 检查，不在前台就拉起。手机要保持 盒子管家 打开并连着盒子，盒子上不常驻。")
            .setPositiveButton("停止守护",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    guardOn=false; handler.removeCallbacks(guardTick);
                    append("[桌面守护] 已停止\n");}})
            .setNegativeButton("继续守护",null).show();
            return;
        }
        if(!adbReady())return;
        append("[桌面守护] 读取已装桌面…\n");
        new Thread(new Runnable(){public void run(){
            final List<String> comps=homeComponents();
            handler.post(new Runnable(){public void run(){
                if(comps.isEmpty()){append("[桌面守护] 没读到桌面列表（盒子不支持 query-activities），先装个桌面再试\n");return;}
                new AlertDialog.Builder(MainActivity.this).setTitle("选择要守护的桌面")
                .setItems(compLabels(comps),new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface d,int w){
                        guardComp=comps.get(w); guardPkg=compPkg(guardComp); guardOn=true;
                        prefs.edit().putString("guard_comp",guardComp).apply();
                        append("[桌面守护] 已启动："+guardComp+"，每 6 秒检查拉起，手机保持连接\n");
                        handler.removeCallbacks(guardTick); handler.post(guardTick);
                    }}).show();
            }});
        }}).start();
    }
    
    private void desktopEmergencyDialog(){
        new AlertDialog.Builder(this).setTitle("桌面应急")
        .setMessage(connStatusText()+"\n\n"+"高风险操作，只在桌面坏了/黑屏时用。\n\n可查看当前默认桌面、立即拉起、设为默认、停用原厂桌面、恢复启用。停用原厂前先确认另一个桌面能正常打开并已设默认，否则可能黑屏。真黑屏了重新打开 盒子管家 点恢复即可。")
        .setPositiveButton("开始",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){desktopEmergencyDialogRun();}})
        .setNegativeButton("取消",null).show();
    }
    private void desktopEmergencyDialogRun(){
        if(!adbReady())return;
        append("[桌面应急] 读取桌面状态…\n");
        new Thread(new Runnable(){public void run(){
            try{
                final String cur=adb.exec("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>&1").trim();
                final List<String> comps=homeComponents();
                handler.post(new Runnable(){public void run(){ emergencyPick(cur,comps); }});
            }catch(Exception e){append("[桌面应急失败] "+e+"\n");}
        }}).start();
    }
    private void emergencyPick(final String cur,final List<String> comps){
        append("[桌面应急] 当前默认桌面："+cur+"\n已装桌面："+comps+"\n");
        if(comps.isEmpty()){append("[桌面应急] 没读到桌面，先在工具页装一个桌面\n");return;}
        new AlertDialog.Builder(this).setTitle("桌面应急（当前："+cur+"）")
        .setItems(compLabels(comps),new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,final int w){
                final String comp=comps.get(w);
                new AlertDialog.Builder(MainActivity.this).setTitle(comp)
                .setItems(new String[]{"立即拉起这个桌面","设为默认桌面","停用这个桌面（谨慎）","恢复启用这个桌面"},
                new DialogInterface.OnClickListener(){public void onClick(DialogInterface dd,int ww){
                    if(ww==0) shellAsync("am start -n "+comp,"拉起桌面");
                    else if(ww==1) shellAsync("cmd package set-home-activity "+comp
                        +" 2>&1; pm set-home-activity "+comp+" 2>&1; input keyevent 3","设默认桌面");
                    else if(ww==3) shellAsync("pm enable "+compPkg(comp),"恢复桌面");
                    else{
                        if(comps.size()<2){append("[桌面应急] 只有一个桌面，不能停用，会黑屏没桌面\n");return;}
                        new AlertDialog.Builder(MainActivity.this).setTitle("停用 "+compPkg(comp)+"？")
                        .setMessage("停用原厂桌面后主页键会走其他桌面。先确认另一个桌面能正常打开并已设默认。恢复：桌面应急里选它点「恢复启用」，或恢复已卸载。")
                        .setPositiveButton("确认停用",new DialogInterface.OnClickListener(){
                            public void onClick(DialogInterface ddd,int www){
                                shellAsync("pm disable-user --user 0 "+compPkg(comp)+"; input keyevent 3","停用桌面");}})
                        .setNegativeButton("取消",null).show();
                    }
                }}).show();
            }}).show();
    }
    
    private void autostartDialog(){
        new AlertDialog.Builder(this).setTitle("自启管理")
        .setMessage(connStatusText()+"\n\n"+"把应用后台运行权限改成「忽略」并强停一次，开机和待机时就不会一堆软件在后台偷偷跑。不是卸载，随时可恢复自启；部分厂商系统可能不生效。")
        .setPositiveButton("开始",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){autostartDialogRun();}})
        .setNegativeButton("取消",null).show();
    }
    private void autostartDialogRun(){
        if(!adbReady())return;
        append("[自启管理] 读取开机自启应用…\n");
        new Thread(new Runnable(){public void run(){
            try{
                String out=adb.exec("cmd package query-receivers --components -a android.intent.action.BOOT_COMPLETED 2>&1");
                final List<String> comps=new ArrayList<String>();
                java.util.regex.Matcher m=java.util.regex.Pattern
                    .compile("([a-zA-Z][\\w.]+)/([\\w.$]+)").matcher(out);
                while(m.find()){ String c=m.group(1)+"/"+m.group(2);
                    if(!corePkg(m.group(1))&&!comps.contains(c)) comps.add(c); }
                if(comps.isEmpty()){
                    final List<String> user=parsePkgs(adb.exec("pm list packages -3"));
                    handler.post(new Runnable(){public void run(){ autostartPick(user,null); }});
                }else{
                    handler.post(new Runnable(){public void run(){ autostartPick(comps,comps); }});
                }
            }catch(Exception e){append("[自启管理失败] "+e+"\n");}
        }}).start();
    }
    private void autostartPick(final List<String> items,final List<String> comps){
        if(items.isEmpty()){append("[自启管理] 没有可管理的应用\n");return;}
        append(comps!=null?"[自启管理] 找到 "+items.size()+" 个开机自启组件\n"
            :"[自启管理] 盒子不支持查自启组件，改按用户应用限制后台运行\n");
        new AlertDialog.Builder(this).setTitle("自启管理：点选应用")
        .setItems(items.toArray(new String[0]),new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,final int w){
                final String item=items.get(w); final String pkg=compPkg(item);
                new AlertDialog.Builder(MainActivity.this).setTitle(pkg)
                .setItems(new String[]{"禁止自启/后台","恢复自启/后台"},
                new DialogInterface.OnClickListener(){public void onClick(DialogInterface dd,int ww){
                    if(ww==0){
                        String cmd=(comps!=null?"pm disable "+item+" 2>&1; ":"")
                            +"cmd appops set "+pkg+" RUN_IN_BACKGROUND ignore 2>&1;"
                            +"cmd appops set "+pkg+" RUN_ANY_IN_BACKGROUND ignore 2>&1";
                        shellAsync(cmd,"禁止自启 "+pkg);
                    }else{
                        String cmd=(comps!=null?"pm enable "+item+" 2>&1; ":"")
                            +"cmd appops set "+pkg+" RUN_IN_BACKGROUND allow 2>&1;"
                            +"cmd appops set "+pkg+" RUN_ANY_IN_BACKGROUND allow 2>&1";
                        shellAsync(cmd,"恢复自启 "+pkg);
                    }
                }}).show();
            }}).show();
    }
    private void adbPushSafe(InputStream in,String path,long len) throws Exception{
        if(adb==null) throw new IOException("调试通道 未连接");
        adb.push(in,path,len);
    }
    private String adbExecSafe(String cmd) throws Exception{
        if(adb==null) throw new IOException("调试通道 未连接");
        return adb.exec(cmd);
    }
    private void channelTestDialog(){
        new AlertDialog.Builder(this).setTitle("传输通道体检")
        .setMessage(connStatusText()+"\n\n七条通道一次测完：调试会话、Shell、属性读取、包管理、文件读写、截屏、按键注入是否可用。未连接时开始体检会报各通道不通，先连接结果才准。")
        .setPositiveButton("开始体检",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){channelTest();}})
        .setNegativeButton("关闭",null).show();
    }
    private void channelTest(){
        final String ip=ipEt.getText().toString().trim();
        append("[通道体检] 开始，盒子 "+ip+" …\n");
        toast("通道体检中，结果稍后弹窗");
        new Thread(new Runnable(){public void run(){
            StringBuilder r=new StringBuilder();
            // 1 ADB shell
            try{ String o=adbExecSafe("echo __ok__; getprop ro.product.model");
                r.append("1 调试终端：").append(o.contains("__ok__")?"通":"异常 "+o.trim()).append("\n");
            }catch(Exception e){ r.append("1 调试终端：不通 ").append(e.getMessage()).append("\n"); }
            // 2 Telnet ports
            StringBuilder tp=new StringBuilder();
            for(int port:new int[]{23,3000,2323}){
                java.net.Socket s=new java.net.Socket();
                try{ s.connect(new java.net.InetSocketAddress(ip,port),1200); tp.append(port).append("开 "); }
                catch(Exception ignored){ tp.append(port).append("关 "); }
                finally{ try{s.close();}catch(Exception ignored){} }
            }
            r.append("2 唤醒通道 端口：").append(tp).append("\n");
            // 3 HTTP pull
            try{
                byte[] data="nettool-channel-test".getBytes("UTF-8");
                HttpPush http=new HttpPush(data,"nettool_test.txt",null);
                String url=http.start();
                if(url==null) r.append("3 HTTP 拉取：手机无局域网 IP\n");
                else{
                    String o=adbExecSafe(HttpPush.downloadCommand(url,"/data/local/tmp/nettool_test.txt"));
                    boolean ok=http.awaitServed(3000);
                    http.stop();
                    r.append("3 HTTP 拉取（wget/curl）：").append(ok?"通":"不通 "+o.trim()).append("\n");
                }
            }catch(Exception e){ r.append("3 HTTP 拉取：不通 ").append(e.getMessage()).append("\n"); }
            // 4 sync push
            try{ byte[] data="nettool-sync-test".getBytes("UTF-8");
                adbPushSafe(new ByteArrayInputStream(data),"/data/local/tmp/nettool_sync.txt",data.length);
                r.append("4 调试文件传输 推送：通\n");
            }catch(Exception e){ r.append("4 调试文件传输 推送：不通 ").append(e.getMessage()).append("\n"); }
            // 5 base64 pull
            try{ String o=adbExecSafe("base64 /data/local/tmp/nettool_sync.txt 2>/dev/null");
                r.append("5 base64 拉取：").append(o.replaceAll("[^A-Za-z0-9+/=]","").length()>0?"通":"不通").append("\n");
            }catch(Exception e){ r.append("5 base64 拉取：不通 ").append(e.getMessage()).append("\n"); }
            // 6 screencap
            try{ String o=adbExecSafe("screencap -p /data/local/tmp/nettool_test.png 2>&1; ls -l /data/local/tmp/nettool_test.png");
                r.append("6 截图 screencap：").append(o.contains("nettool_test.png")&&!o.contains("No such")?"通":"不通 "+o.trim()).append("\n");
            }catch(Exception e){ r.append("6 截图：不通 ").append(e.getMessage()).append("\n"); }
            // 7 storage + pm
            try{ String o=adbExecSafe("touch /data/local/tmp/nettool_w && echo __w__; pm list packages | head -1; df -h /data | tail -1");
                r.append("7 存储可写+pm：").append(o.contains("__w__")?"通":"不通 ").append(o.trim().replace("\n"," | ")).append("\n");
            }catch(Exception e){ r.append("7 存储+pm：不通 ").append(e.getMessage()).append("\n"); }
            final String report=r.toString();
            append("[通道体检结果]\n"+report);
            handler.post(new Runnable(){public void run(){showTextDialog("传输通道体检",report);}});
        }}).start();
    }
    // ---- desktop install ----
    // name, desc, versions{label,urlSpec,file,pkg,comp,note}
    private static final String[][][] DESKTOP_CARDS={
        {{"HaloTV 桌面","免费开源 Android TV 桌面（基于 Aerial 二次开发）：无广告、无推荐流，毛玻璃底栏+航拍壁纸+翻页时钟屏保，替换原厂广告首页。适合多数电视/盒子；标准版与守护版同包名不能同时装，升级按原版别覆盖，轻量版是独立包名可共存。来源：GitHub 开源项目 Null9797/halo-tv，下载走官方直链，失败自动换镜像。"},
         {"标准版","github:Null9797/halo-tv:standard","halotv-standard.apk","app.halotv.launcher","app.halotv.launcher/app.orchard.tv.MainActivity","Android 5.0+ · 首次安装优先试这版，功能最全，约 6.1MB。装后可选设为默认/开启守护；主页键仍回原厂再改守护版。"},
         {"守护版","github:Null9797/halo-tv:guard","halotv-guard.apk","app.halotv.launcher","app.halotv.launcher/app.orchard.tv.MainActivity","Android 5.0+ · 电视限制第三方桌面、不给 HOME 入口、原厂老抢占时用，自带桌面守护，约 6.1MB。与标准版同包名，换版别等于覆盖安装。"},
         {"轻量版","github:Null9797/halo-tv:lite","halotv-lite.apk","app.halotv.launcher.lite","app.halotv.launcher.lite/app.orchard.tv.lite.HomeActivity","Android 4.0+ · 老盒子/低配/安卓 4.4 用，功能精简、占用小，约 2.8MB。独立包名，可与标准版共存对比。"}},
        {{"Aerial 桌面","参照 Apple TV（tvOS）风格的开源桌面：没有广告和推荐流，只有你的 App、壁纸和航拍屏保。免 root、不动系统应用，随时可切回原厂。适合想要干净大图标界面的电视；老电视选轻量版。来源：GitHub 开源项目 pengchujin/aerial-tv，官方直链+镜像自动换线。"},
         {"标准版","github:pengchujin/aerial-tv:aerial-standard","aerial-standard.apk","app.orchard.tv","app.orchard.tv/app.orchard.tv.MainActivity","Android 5.0+ · 能装桌面类 APK 的电视先装这版，约 3.1MB。装后可选设为默认/开启守护。"},
         {"守护版","github:pengchujin/aerial-tv:aerial-guard","aerial-guard.apk","app.orchard.tv","app.orchard.tv/app.orchard.tv.MainActivity","Android 5.0+ · 固件拒绝第三方桌面或原厂抢占主页时用，自带守护，约 3.1MB。与标准版同包名，换版别等于覆盖安装。"},
         {"轻量版","github:pengchujin/aerial-tv:aerial-lite","aerial-lite.apk","app.orchard.tv","app.orchard.tv/app.orchard.tv.MainActivity","Android 4.0–4.4 老电视用（测试版，无桌面守护），约 1MB。与标准版同包名，老盒子别先装标准版再降级覆盖。"}},
        {{"当贝桌面/市场","国内常用电视桌面+应用市场：桌面版大图标、老人易用，自带文件管理/清理；市场版用来装电视应用。注意桌面/市场可能带推荐内容，不如 HaloTV/Aerial 干净。来源：当贝官网。桌面版从官网页面解析 APK 直链，官网改版解析不到时会明确报错，可改装市场版后在市场里装当贝桌面。"},
         {"桌面版","page:http://www.dangbei.com/zhuomian/","dangbei-launcher.apk","com.dangbei.tvlauncher","","当贝桌面本体，装后可选设为默认/开启守护。下载：官网页面解析直链（http/https 自动试）。解析失败别反复点，改装下面市场版再在市场里搜当贝桌面。"},
         {"市场版","https://dlap1.dbkan.com/update/dangbeimarket.apk|http://dlap1.dbkan.com/update/dangbeimarket.apk","dangbeimarket.apk","com.dangbeimarket","NOT_HOME","当贝市场（应用商店，不是桌面）：装完打开它，可在里面装当贝桌面和其它电视应用。安装后选项不生效，装完直接打开使用。线路：官方直链 https 优先、http 兜底。"}},
        {{"沙发桌面/管家","老牌电视桌面+应用市场：桌面版简单易用、主题多，适合老盒子；管家版用来装应用。可能带推荐内容，干净程度不如开源桌面。来源：沙发网官网。桌面版从官网页面解析 APK 直链，解析不到时改装管家版后在管家里面装沙发桌面。"},
         {"桌面版","page:http://www.shafa.com/launcher","shafa-launcher.apk","com.shafa.launcher","","沙发桌面本体，装后可选设为默认/开启守护。下载：官网页面解析直链（http/https 自动试）。解析失败改装下面管家版再在里面搜沙发桌面。"},
         {"管家版","https://app.shafa.com/shafa.apk|http://app.shafa.com/shafa.apk","shafa.apk","","NOT_HOME","沙发管家（应用市场，不是桌面）：装完打开它，可在里面装沙发桌面和其它电视应用。安装后选项不生效。线路：官方直链 https 优先、http 兜底。"}},
        {{"Leanback 桌面","Google Android TV 官方 Leanback 风格桌面的开源延续版（Leanback on Fire）：横向卡片行、应用分类、推荐行，接近原生安卓 TV。适合安卓 5.0+ 电视/盒子，安卓 4.4 别装。来源：GitHub 开源项目 tsynik/LeanbackLauncher，官方 Release 直链+镜像自动换线，不再只靠 GitHub 接口。"},
         {"最新版","github:tsynik/LeanbackLauncher:LeanbackOnFire","leanback.apk","com.amazon.tv.leanbacklauncher","","最新 Release 的 LeanbackOnFire 包。装后自动按包名找 HOME 入口再设默认/守护；找不到入口会提示按主页键手动选。推荐行/天气等功能在部分固件上可能不完整。"}},
        {{"FLauncher 桌面","开源电视桌面（Flutter，GPL-3.0，osrosal 维护版）：分类、行/网格布局、壁纸时钟，可显示侧载应用，无广告。适合较新电视/盒子，安卓 4.4 老盒子别选（优先 HaloTV/Aerial 轻量版）。必须按 CPU 选 32/64 位，选错会装不上。来源：GitHub osrosal/flauncher，官方 Release 直链+镜像自动换线。"},
         {"32位版","github:osrosal/flauncher:armeabi-v7a","flauncher-32.apk","me.efesser.flauncher","","armeabi-v7a：多数电视盒子选这版。不确定架构先选 32 位，兼容面更广。装后自动按包名找 HOME 入口设默认/守护。"},
         {"64位版","github:osrosal/flauncher:arm64-v8a","flauncher-64.apk","me.efesser.flauncher","","arm64-v8a：确认盒子是 64 位系统再选，性能更好；32 位系统装这版会失败。装后自动按包名找 HOME 入口设默认/守护。"}}
    };
    private void desktopDialog(){
        ScrollView sv=new ScrollView(this); sv.setBackgroundColor(BG);
        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(16),dp(12),dp(16),dp(20)); sv.addView(col);
        col.addView(connStatusView(),margins(new LinearLayout.LayoutParams(-1,-2),0,12));
        TextView intro=tv("选桌面和版本，下载后自动装到盒子。安装后可选仅安装、设为默认桌面或开启守护。老盒子（安卓 4.4）选轻量版；原厂不让换桌面选守护版。",13,false);
        intro.setTextColor(MUTED); col.addView(intro,margins(new LinearLayout.LayoutParams(-1,-2),0,12));
        for(String[][] card:DESKTOP_CARDS) col.addView(desktopCard(card),margins(new LinearLayout.LayoutParams(-1,-2),0,14));
        Button custom=btn("自定义 APK 直链…",new View.OnClickListener(){public void onClick(View v){
            final EditText urlEt=new EditText(MainActivity.this);
            urlEt.setHint("https://…/xxx.apk"); urlEt.setSingleLine(true);
            new AlertDialog.Builder(MainActivity.this).setTitle("APK 直链").setView(urlEt)
            .setPositiveButton("下载安装",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface dd,int ww){
                    downloadAndInstall(urlEt.getText().toString().trim(),"desktop.apk","自定义桌面",0,"","");}})
            .setNegativeButton("取消",null).show();
        }});
        custom.setBackground(rounded(GREY,16)); col.addView(custom,new LinearLayout.LayoutParams(-1,dp(50)));
        new AlertDialog.Builder(this).setTitle("安装 TV 桌面").setView(sv)
        .setNegativeButton("关闭",null).show();
    }
    private View desktopCard(final String[][] card){
        LinearLayout c=whiteCard();
        c.addView(tv(card[0][0],20,true));
        TextView desc=tv(card[0][1],13,false); desc.setTextColor(MUTED);
        c.addView(desc,margins(new LinearLayout.LayoutParams(-1,-2),2,10));
        TextView vLabel=tv("选择版本",12,true); vLabel.setTextColor(MUTED); c.addView(vLabel);
        final int[] selVer={1}; final int[] selAfter={0};
        LinearLayout vRow=new LinearLayout(this); vRow.setOrientation(LinearLayout.HORIZONTAL);
        final Button[] vBtns=new Button[card.length-1];
        final TextView note=tv("",12,false); note.setTextColor(MUTED);
        note.setBackground(rounded(GREY,14)); note.setPadding(dp(12),dp(10),dp(12),dp(10));
        for(int i=1;i<card.length;i++){
            final int idx=i;
            Button b=btn(card[i][0],new View.OnClickListener(){public void onClick(View v){
                selVer[0]=idx; note.setText(card[idx][0]+" 说明\n"+card[idx][5]);
                for(int j=0;j<vBtns.length;j++){
                    boolean on=j==idx-1;
                    vBtns[j].setBackground(on?rounded(0xFFE3EEFF,16):rounded(GREY,16));
                    vBtns[j].setTextColor(on?BLUE:TEXT);
                }
            }});
            vBtns[i-1]=b;
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(46),1);
            if(i>1)lp.setMargins(dp(8),0,0,0);
            vRow.addView(b,lp);
        }
        c.addView(vRow,margins(new LinearLayout.LayoutParams(-1,-2),6,8));
        note.setText(card[1][0]+" 说明\n"+card[1][5]);
        vBtns[0].setBackground(rounded(0xFFE3EEFF,16)); vBtns[0].setTextColor(BLUE);
        for(int j=1;j<vBtns.length;j++)vBtns[j].setBackground(rounded(GREY,16));
        c.addView(note,margins(new LinearLayout.LayoutParams(-1,-2),0,10));
        TextView aLabel=tv("安装后",12,true); aLabel.setTextColor(MUTED); c.addView(aLabel);
        LinearLayout aRow=new LinearLayout(this); aRow.setOrientation(LinearLayout.HORIZONTAL);
        aRow.setBackground(rounded(GREY,16)); aRow.setPadding(dp(4),dp(4),dp(4),dp(4));
        final String[] afterNames={"仅安装","设为默认桌面","开启守护"};
        final Button[] aBtns=new Button[3];
        for(int i=0;i<3;i++){
            final int idx=i;
            Button b=btn(afterNames[i],new View.OnClickListener(){public void onClick(View v){
                selAfter[0]=idx;
                for(int j=0;j<3;j++){
                    boolean on=j==idx;
                    aBtns[j].setBackground(on?rounded(CARD,14):rounded(GREY,14));
                    aBtns[j].setTextColor(on?BLUE:TEXT);
                }
            }});
            aBtns[i]=b; aRow.addView(b,new LinearLayout.LayoutParams(0,dp(42),1));
        }
        aBtns[0].setBackground(rounded(CARD,14)); aBtns[0].setTextColor(BLUE);
        c.addView(aRow,margins(new LinearLayout.LayoutParams(-1,-2),6,6));
        TextView aHint=tv("设为默认：装完自动设 HOME 并按主页键；开启守护：再加 盒子管家 每 6 秒巡检拉回（守护版桌面自带守护可只选设默认）。",11,false);
        aHint.setTextColor(MUTED); c.addView(aHint,margins(new LinearLayout.LayoutParams(-1,-2),0,10));
        Button install=btn("下载并安装",new View.OnClickListener(){public void onClick(View v){
            String[] ver=card[selVer[0]];
            downloadAndInstall(ver[1],ver[2],card[0][0]+" "+ver[0],selAfter[0],ver[3],ver[4]);
        }});
        primary(install);
        c.addView(install,new LinearLayout.LayoutParams(-1,dp(52)));
        return c;
    }
    // Repo names verified 2026-12-25: Null9797/halo-tv (latest v5.3-halo,
    // assets HaloTV-5.3-standard/guard/lite.apk), pengchujin/aerial-tv
    // (assets aerial-standard/guard/lite.apk). The old code only tried
    // api.github.com, which domestic networks often block/rate-limit
    // (FileNotFoundException on the api URL). Now: direct
    // releases/latest/download first, api as fallback, then mirrors.
    private String fetchText(String url) throws Exception{
        for(int hop=0;hop<6;hop++){
            java.net.HttpURLConnection c=(java.net.HttpURLConnection)new java.net.URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android) NetTool");
            c.setConnectTimeout(12000); c.setReadTimeout(20000);
            int code=c.getResponseCode();
            if(code>=300&&code<400){
                String loc=c.getHeaderField("Location");
                if(loc==null)throw new IOException("重定向无地址");
                url=new java.net.URL(new java.net.URL(url),loc).toString(); continue;
            }
            if(code!=200)throw new IOException("HTTP "+code+" "+url);
            InputStream in=c.getInputStream();
            ByteArrayOutputStream o=new ByteArrayOutputStream(); byte[] buf=new byte[16384]; int r;
            while((r=in.read(buf))>0){ o.write(buf,0,r); if(o.size()>3*1024*1024)break; }
            in.close();
            return new String(o.toByteArray(),"UTF-8");
        }
        throw new IOException("重定向次数太多");
    }
    // 官网页面型桌面（当贝/沙发桌面版）：页面里解析 .apk 直链，http/https 都试
    private List<String> pageApkCandidates(String page,StrCb show){
        List<String> urls=new ArrayList<String>();
        List<String> pages=new ArrayList<String>(); pages.add(page);
        if(page.startsWith("http://"))pages.add("https://"+page.substring(7));
        else if(page.startsWith("https://"))pages.add("http://"+page.substring(8));
        for(String pg:pages){
            try{
                if(show!=null)show.run("打开官网页面解析下载地址："+pg);
                String html=fetchText(pg);
                java.util.regex.Matcher m=java.util.regex.Pattern
                    .compile("href\\s*=\\s*[\"']([^\"']+\\.apk[^\"']*)[\"']",java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(html);
                while(m.find()){
                    String u=new java.net.URL(new java.net.URL(pg),m.group(1)).toString();
                    if(!urls.contains(u))urls.add(u);
                }
                if(!urls.isEmpty())break;
            }catch(Exception e){
                if(show!=null)show.run("官网页面打不开（"+e.getMessage()+"），换一条线路试…");
            }
        }
        return urls;
    }
    private List<String> githubCandidates(String spec,StrCb show){
        String[] p=spec.split(":",3); // github:owner/repo:keyword
        String repo=p[1], kw=p.length>2?p[2]:"";
        List<String> urls=new ArrayList<String>();
        if(repo.equals("pengchujin/aerial-tv")&&kw.length()>0)
            urls.add("https://github.com/"+repo+"/releases/latest/download/"+kw+".apk");
        else if(repo.equals("Null9797/halo-tv")){
            String ver=null;
            try{
                java.net.HttpURLConnection c=(java.net.HttpURLConnection)
                    new java.net.URL("https://github.com/"+repo+"/releases/latest").openConnection();
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent","Mozilla/5.0 NetTool");
                c.setConnectTimeout(10000); c.setReadTimeout(15000);
                String loc=c.getHeaderField("Location");
                if(loc!=null){
                    java.util.regex.Matcher m=java.util.regex.Pattern
                        .compile("tag/v([0-9.]+)").matcher(loc);
                    if(m.find()) ver=m.group(1);
                }
                c.disconnect();
            }catch(Exception e){ if(show!=null)show.run("查最新版本失败（"+e.getMessage()+"），用已知版本 5.3 试"); }
            if(ver==null) ver="5.3";
            urls.add("https://github.com/"+repo+"/releases/latest/download/HaloTV-"+ver+"-"+kw+".apk");
            urls.add("https://github.com/"+repo+"/releases/download/v"+ver+"-halo/HaloTV-"+ver+"-"+kw+".apk");
        }
        // generic: latest tag -> expanded_assets page lists asset links
        // without api.github.com (Leanback/FLauncher previously api-only,
        // which domestic networks block/rate-limit)
        try{
            java.net.HttpURLConnection c=(java.net.HttpURLConnection)
                new java.net.URL("https://github.com/"+repo+"/releases/latest").openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent","Mozilla/5.0 NetTool");
            c.setConnectTimeout(10000); c.setReadTimeout(15000);
            String loc=c.getHeaderField("Location"); c.disconnect();
            if(loc!=null&&loc.contains("/tag/")){
                String tag=loc.substring(loc.indexOf("/tag/")+5);
                String html=fetchText("https://github.com/"+repo+"/releases/expanded_assets/"+tag);
                java.util.regex.Matcher m=java.util.regex.Pattern
                    .compile("href\\s*=\\s*\"(/"+java.util.regex.Pattern.quote(repo)
                        +"/releases/download/[^\"]+\\.apk)\"").matcher(html);
                String first=null;
                while(m.find()){
                    String u="https://github.com"+m.group(1);
                    if(first==null)first=u;
                    if(kw.length()==0||u.toLowerCase().contains(kw.toLowerCase())){
                        if(!urls.contains(u))urls.add(u); first=null; break;
                    }
                }
                if(first!=null&&kw.length()==0&&!urls.contains(first))urls.add(first);
            }
        }catch(Exception e){
            if(show!=null)show.run("查 Release 资产失败（"+e.getMessage()+"），改走接口/镜像");
        }
        // api fallback only when no direct candidate yet
        if(urls.isEmpty()) try{
            String api="https://api.github.com/repos/"+repo+"/releases/latest";
            java.net.HttpURLConnection c=(java.net.HttpURLConnection)new java.net.URL(api).openConnection();
            c.setRequestProperty("User-Agent","NetTool");
            c.setRequestProperty("Accept","application/vnd.github+json");
            c.setConnectTimeout(12000); c.setReadTimeout(20000);
            int code=c.getResponseCode();
            if(code==200){
                InputStream in=c.getInputStream();
                ByteArrayOutputStream o=new ByteArrayOutputStream(); byte[] buf=new byte[8192]; int r;
                while((r=in.read(buf))>0)o.write(buf,0,r); in.close();
                String json=new String(o.toByteArray(),"UTF-8");
                java.util.regex.Matcher m=java.util.regex.Pattern
                    .compile("\"browser_download_url\"\\s*:\\s*\"([^\"]+\\.apk)\"").matcher(json);
                String first=null;
                while(m.find()){
                    String u=m.group(1);
                    if(first==null)first=u;
                    if(kw.length()==0||u.toLowerCase().contains(kw.toLowerCase())){urls.add(u);first=null;break;}
                }
                if(first!=null)urls.add(first);
            }else if(show!=null) show.run("GitHub 接口 HTTP "+code+"（国内直连常被限流），改走直链/镜像");
        }catch(Exception e){
            if(show!=null) show.run("GitHub 接口连不上（"+e.getMessage()+"），改走直链/镜像");
        }
        // mirrors for every github.com candidate
        List<String> mirrored=new ArrayList<String>();
        for(String u:urls) if(u.startsWith("https://github.com/")){
            mirrored.add("https://gh-proxy.com/"+u);
            mirrored.add("https://ghfast.top/"+u);
        }
        urls.addAll(mirrored);
        return urls;
    }
    private byte[] downloadWithFallbacks(List<String> urls,String label,StrCb show) throws Exception{
        Exception last=null;
        for(int i=0;i<urls.size();i++){
            try{
                if(show!=null)show.run("下载 "+label+"（线路 "+(i+1)+"/"+urls.size()
                    +(urls.get(i).contains("gh-proxy")||urls.get(i).contains("ghfast")?" · 镜像":" · 直连")+"）…");
                return downloadBytes(urls.get(i),label,show);
            }catch(Exception e){
                last=e;
                if(show!=null)show.run("线路 "+(i+1)+" 失败："+e.getMessage()
                    +(i+1<urls.size()?"，换下一条…":""));
            }
        }
        throw new IOException("所有下载线路都失败。可换网络/开代理后重试，或在电脑下载 APK 后用连接页「装APK」装。最后错误："
            +(last==null?"":last.getMessage()));
    }
    private void downloadAndInstall(final String url0,final String fileName,final String label,final int after,final String pkg,final String comp){
        if(desktopBusy){ toast("正在下载安装，稍等一下"); return; }
        if(!adbReady())return;
        desktopBusy=true;
        // progress must be visible on THIS page: append() only writes the
        // connection-page terminal, which read as "点安装无响应" here.
        final TextView prog=tv("准备下载 "+label+" …",15,false);
        prog.setLineSpacing(dp(4),1f);
        LinearLayout pbox=new LinearLayout(this); pbox.setOrientation(LinearLayout.VERTICAL);
        pbox.setPadding(dp(20),dp(14),dp(20),dp(6));
        ProgressBar bar=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        pbox.addView(prog); pbox.addView(bar,margins(new LinearLayout.LayoutParams(-1,-2),12,6));
        final AlertDialog dlg=new AlertDialog.Builder(this).setTitle("安装 TV 桌面")
            .setView(pbox).setCancelable(false)
            .setPositiveButton("后台继续",null).create();
        dlg.show();
        final StrCb show=new StrCb(){public void run(final String msg){
            append("[桌面] "+msg+"\n");
            handler.post(new Runnable(){public void run(){
                if(dlg.isShowing()) prog.setText(msg); }});}};
        toast("开始下载 "+label);
        new Thread(new Runnable(){public void run(){
            try{
                byte[] data;
                if(url0.startsWith("github:")){
                    show.run("正在解析下载地址（官方直链优先，失败自动换镜像）…");
                    data=downloadWithFallbacks(githubCandidates(url0,show),label,show);
                }else if(url0.startsWith("page:")){
                    List<String> cands=pageApkCandidates(url0.substring(5),show);
                    if(cands.isEmpty())throw new IOException("官网页面没解析到 APK 直链（官网可能改版）。改装本卡片的市场/管家版，在里面搜桌面安装；或电脑下载后用连接页「装APK」装。");
                    data=downloadWithFallbacks(cands,label,show);
                }else if(url0.contains("|")){
                    show.run("正在连接下载（官方直链，多线路自动换）…");
                    data=downloadWithFallbacks(java.util.Arrays.asList(url0.split("\\|")),label,show);
                }else{
                    show.run("正在连接下载…");
                    data=downloadBytes(url0,label,show);
                }
                show.run("下载完成 "+(data.length/1024)+"KB，正在推送安装到盒子…（推送进度在连接页终端）");
                boolean installed=installFromStream(new ByteArrayInputStream(data),fileName,data.length);
                if(!installed){
                    show.run("安装未成功（pm 输出在连接页终端，常见：签名冲突/版本降级/空间不足），已跳过设为默认/开启守护");
                }else if("NOT_HOME".equals(comp)){
                    show.run("安装成功。这是应用市场不是桌面：打开它，在里面搜桌面/应用安装即可。");
                }else if(after==0||pkg.length()==0){
                    show.run("安装成功。装完在盒子上按主页键，选新桌面并点「始终」");
                }else{
                    Thread.sleep(1500);
                    String useComp=comp;
                    for(String hc:homeComponents()) if(compPkg(hc).equals(pkg)){useComp=hc;break;}
                    if(useComp==null||!useComp.contains("/")){
                        show.run("安装成功，但没读到它的 HOME 入口（盒子不支持查询或它不是桌面）。按主页键手动选新桌面并点「始终」，已跳过自动设默认/守护。");
                    }else{
                    String out=adb.exec("cmd package set-home-activity "+useComp
                        +" 2>&1; pm set-home-activity "+useComp+" 2>&1; am start -n "+useComp+" 2>&1; input keyevent 3");
                    show.run("安装成功，已设为默认并拉起。若主页键仍回原厂，说明固件限制第三方桌面，改装守护版或开桌面守护");
                    if(after==2){
                        guardComp=useComp; guardPkg=pkg; guardOn=true;
                        prefs.edit().putString("guard_comp",guardComp).apply();
                        handler.post(new Runnable(){public void run(){
                            handler.removeCallbacks(guardTick); handler.post(guardTick);}});
                        show.run("安装成功，已设为默认并开启桌面守护：每 6 秒检查拉回，手机保持 盒子管家 打开并连接");
                    }
                    }
                }
            }catch(Exception e){
                String m=String.valueOf(e.getMessage());
                boolean linkDead=m.contains("Broken pipe")||m.contains("abort")
                    ||m.contains("reset")||m.contains("closed")||m.contains("EOF")
                    ||m.contains("not connected")||(adb!=null&&!adb.connected);
                show.run("安装失败："+e+(linkDead
                    ?"\n\n调试通道 好像断开了：先去连接页重连盒子，再回来点安装。下载好的包不用重下也可以在连接页装 APK。"
                    :"\n\n下载/安装进度和详细输出在连接页终端。"));
                toast("桌面安装失败，看弹窗说明");
            }finally{
                desktopBusy=false;
                handler.post(new Runnable(){public void run(){
                    if(dlg.isShowing()) dlg.getButton(AlertDialog.BUTTON_POSITIVE).setText("关闭"); }});
            }
        }}).start();
    }
    private byte[] downloadBytes(String url,String label) throws Exception{
        return downloadBytes(url,label,null);
    }
    private byte[] downloadBytes(String url,String label,StrCb progress) throws Exception{
        for(int hop=0;hop<6;hop++){
            java.net.HttpURLConnection c=(java.net.HttpURLConnection)new java.net.URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android) NetTool");
            c.setConnectTimeout(15000); c.setReadTimeout(60000);
            int code=c.getResponseCode();
            if(code>=300&&code<400){
                String loc=c.getHeaderField("Location");
                if(loc==null)throw new IOException("重定向无地址");
                url=new java.net.URL(new java.net.URL(url),loc).toString();
                continue;
            }
            if(code!=200)throw new IOException("下载 HTTP "+code+" "+url);
            long total=c.getContentLengthLong();
            InputStream in=c.getInputStream();
            ByteArrayOutputStream o=new ByteArrayOutputStream();
            byte[] buf=new byte[65536]; int r; int lastPct=-1;
            while((r=in.read(buf))>0){
                o.write(buf,0,r);
                if(o.size()>200L*1024*1024)throw new IOException("文件太大");
                if(total>0){int pct=(int)(o.size()*100/total);
                    if(pct!=lastPct&&pct%5==0){lastPct=pct;
                        String msg="下载 "+label+" "+pct+"% ("+(o.size()/1024)+"/"+(total/1024)+"KB)";
                        if(progress!=null)progress.run(msg); else append("[桌面] "+msg+"\n");}}
                else if(o.size()%(512*1024)<65536&&progress!=null)
                    progress.run("下载 "+label+" 已下载 "+(o.size()/1024)+"KB…");
            }
            in.close();
            if(o.size()<1024)throw new IOException("下载内容异常（"+o.size()+" 字节），链接可能失效");
            return o.toByteArray();
        }
        throw new IOException("重定向次数太多");
    }
    // ================= quick-function full pages (screenshot layout) =================
    private View subView=null;
    private View subParentView=null; // 二级页保留在三级页下面，返回只退一级
    private interface StrCb{ void run(String s); }
    private void showSub(View v){
        closeAllSub(); subView=v;
        // secondary pages have their own back button; hide floating nav so it
        // never covers bottom controls (remote dpad, slim action bar, ...)
        if(navView!=null) navView.setVisibility(View.GONE);
        int pos=Math.max(0,rootLayout.getChildCount()-1);
        rootLayout.addView(v,pos,new FrameLayout.LayoutParams(-1,-1));
        rootLayout.bringChildToFront(rootLayout.getChildAt(rootLayout.getChildCount()-1));
    }
    // 三级页：当前二级页不销毁、只隐藏，返回时原样恢复（含滚动位置）
    private void showSubNested(View v){
        subParentView=subView;
        if(subParentView!=null) subParentView.setVisibility(View.GONE);
        subView=v;
        if(navView!=null) navView.setVisibility(View.GONE);
        int pos=Math.max(0,rootLayout.getChildCount()-1);
        rootLayout.addView(v,pos,new FrameLayout.LayoutParams(-1,-1));
        rootLayout.bringChildToFront(rootLayout.getChildAt(rootLayout.getChildCount()-1));
    }
    private void closeSub(){
        if(subView!=null&&rootLayout!=null) rootLayout.removeView(subView);
        if(subParentView!=null){
            subView=subParentView; subParentView=null;
            subView.setVisibility(View.VISIBLE);
            if(navView!=null) navView.setVisibility(View.GONE);
            return;
        }
        subView=null;
        if(navView!=null) navView.setVisibility(View.VISIBLE);
    }
    private void closeAllSub(){
        if(subView!=null&&rootLayout!=null) rootLayout.removeView(subView);
        if(subParentView!=null&&rootLayout!=null) rootLayout.removeView(subParentView);
        subView=null; subParentView=null;
        if(navView!=null) navView.setVisibility(View.VISIBLE);
    }
    @Override public void onBackPressed(){
        if(subView!=null){ closeSub(); return; }
        if(curPage>=4){ showPage(pageReturn); return; }
        super.onBackPressed();
    }
    private LinearLayout subCol(String title,String sub,String right,View.OnClickListener rightL){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(BG); c.setPadding(dp(18),dp(14),dp(18),dp(24));
        LinearLayout hr=new LinearLayout(this); hr.setOrientation(LinearLayout.HORIZONTAL);
        hr.setGravity(Gravity.CENTER_VERTICAL);
        Button back=btn("‹",new View.OnClickListener(){public void onClick(View v){closeSub();}});
        back.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,26);
        back.setBackground(rounded(CARD,24)); back.setElevation(dp(1));
        hr.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout tx=new LinearLayout(this); tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(14),0,0,0);
        TextView ttl=tv(title,24,true); ttl.setSingleLine(true);
        ttl.setEllipsize(android.text.TextUtils.TruncateAt.END); tx.addView(ttl);
        if(sub!=null&&sub.length()>0){ TextView st=tv(sub,11,true); st.setTextColor(MUTED);
            st.setSingleLine(true); st.setEllipsize(android.text.TextUtils.TruncateAt.END);
            st.setLetterSpacing(0.08f); tx.addView(st); }
        hr.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
        if(right!=null){
            TextView pill=tv(right,12,true); pill.setTextColor(BLUE); pill.setGravity(Gravity.CENTER);
            pill.setBackground(rounded(0xFFE3EEFF,18)); pill.setPadding(dp(14),dp(8),dp(14),dp(8));
            if(rightL!=null){ pill.setClickable(true); pill.setOnClickListener(rightL); }
            hr.addView(pill);
        }
        c.addView(hr,margins(new LinearLayout.LayoutParams(-1,-2),0,14));
        return c;
    }
    private void showSubScroll(LinearLayout c){
        ScrollView sv=new ScrollView(this); sv.setBackgroundColor(BG); sv.addView(c); showSub(sv);
    }
    private void showSubScrollNested(LinearLayout c){
        ScrollView sv=new ScrollView(this); sv.setBackgroundColor(BG); sv.addView(c); showSubNested(sv);
    }
    private TextView infoCard(String text,int bg,int fg){
        TextView t=tv(text,13,false); t.setTextColor(adaptFg(fg)); t.setLineSpacing(dp(3),1f);
        t.setBackground(rounded(bg,22)); t.setPadding(dp(16),dp(14),dp(16),dp(14));
        return t;
    }
    private LinearLayout kvCard(String[][] rows){ return kvCardRefs(rows,null); }
    private LinearLayout kvCardRefs(String[][] rows,TextView[] valRefs){
        LinearLayout card=whiteCard(); card.setPadding(dp(18),dp(8),dp(18),dp(8));
        for(int i=0;i<rows.length;i++){
            LinearLayout r=new LinearLayout(this); r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL); r.setPadding(0,dp(11),0,dp(11));
            TextView dot=tv("●",8,false); dot.setTextColor(0xFFC4C9D1); r.addView(dot);
            TextView k=tv(rows[i][0],15,true); k.setPadding(dp(10),0,0,0);
            r.addView(k,new LinearLayout.LayoutParams(dp(120),-2));
            TextView v=tv(rows[i][1],14,false); v.setTextColor(MUTED);
            if(valRefs!=null&&i<valRefs.length) valRefs[i]=v;
            r.addView(v,new LinearLayout.LayoutParams(0,-2,1));
            card.addView(r);
            if(i<rows.length-1){ View d=new View(this); d.setBackgroundColor(GREY);
                card.addView(d,new LinearLayout.LayoutParams(-1,dp(1))); }
        }
        return card;
    }
    private Button bigBtn(String s,boolean primaryBtn,View.OnClickListener l){
        Button b=btn(s,l); b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,16);
        if(primaryBtn) primary(b); else { b.setBackground(rounded(GREY,18)); }
        return b;
    }
    private void execUi(final String cmd,final StrCb cb){ execUiTimeout(cmd,0,cb); }
    private void execUiTimeout(final String cmd,final int timeoutMs,final StrCb cb){
        new Thread(new Runnable(){public void run(){
            String out;
            try{ out=isAdbConnected()?(timeoutMs>0?adb.execTimeout(cmd,timeoutMs):adb.exec(cmd)):"__NOCONN__"; }
            catch(Exception e){ out="__ERR__"+e; }
            final String o=out;
            handler.post(new Runnable(){public void run(){cb.run(o);}});
        }}).start();
    }

    // ---- 安装 TV 桌面 page ----
    private void desktopPage(){
        final LinearLayout c=subCol("安装TV桌面","TV LAUNCHER · 多桌面多版本","点此刷新",
            new View.OnClickListener(){public void onClick(View v){desktopPage();}});
        LinearLayout hr=new LinearLayout(this); hr.setOrientation(LinearLayout.HORIZONTAL);
        hr.setGravity(Gravity.CENTER_VERTICAL);
        hr.addView(tv("选择电视桌面",19,true),new LinearLayout.LayoutParams(0,-2,1));
        TextView cnt=tv("共 "+DESKTOP_CARDS.length+" 个桌面",12,false); cnt.setTextColor(MUTED); hr.addView(cnt);
        c.addView(hr,margins(new LinearLayout.LayoutParams(-1,-2),2,12));
        c.addView(connStatusView(),margins(new LinearLayout.LayoutParams(-1,-2),0,12));
        c.addView(infoCard("怎么选：安卓 5.0+ 先试 HaloTV/Aerial 标准版（干净无广告）；原厂抢占主页选守护版；安卓 4.4 老盒子选轻量版。当贝/沙发是国内桌面+市场，可能带推荐；Leanback 是原生安卓 TV 风格；FLauncher 按 32/64 位选。下载都走官方直链，GitHub 类失败自动换镜像，弹窗会显示当前线路。",CARD,MUTED),
            margins(new LinearLayout.LayoutParams(-1,-2),0,14));
        for(int i=0;i<DESKTOP_CARDS.length;i++){
            if(i==2) c.addView(section("MORE · 更多","国内桌面/市场与开源桌面"));
            c.addView(desktopCard2(DESKTOP_CARDS[i]),margins(new LinearLayout.LayoutParams(-1,-2),0,14));
        }
        c.addView(infoCard("自定义直链：把任意桌面 APK 直链粘进来下载安装（不自动设默认，装完按主页键选）。只填你信任的来源。",CARD,MUTED),margins(new LinearLayout.LayoutParams(-1,-2),0,10));
        Button custom=bigBtn("自定义 APK 直链…",false,new View.OnClickListener(){
            public void onClick(View v){
                final EditText urlEt=edit("","https://…/xxx.apk");
                new AlertDialog.Builder(MainActivity.this).setTitle("APK 直链").setView(urlEt)
                .setPositiveButton("下载安装",new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface dd,int ww){
                        downloadAndInstall(urlEt.getText().toString().trim(),"desktop.apk","自定义桌面",0,"","");}})
                .setNegativeButton("取消",null).show();
            }});
        c.addView(custom,new LinearLayout.LayoutParams(-1,dp(52)));
        showSubScroll(c);
    }
    private View desktopCard2(final String[][] card){
        LinearLayout c=whiteCard();
        LinearLayout hr=new LinearLayout(this); hr.setOrientation(LinearLayout.HORIZONTAL);
        String nm=card[0][0];
        boolean halo=nm.contains("Halo"), aerial=nm.contains("Aerial");
        String icTxt=halo?"HaloTV":aerial?"Aerial":nm.contains("当贝")?"当贝"
            :nm.contains("沙发")?"沙发":nm.contains("Leanback")?"Lean\nback"
            :nm.contains("FLauncher")?"FL":"桌";
        TextView ic=tv(icTxt,halo||aerial?13:15,true);
        ic.setTextColor(Color.WHITE); ic.setGravity(Gravity.CENTER);
        GradientDrawable ig=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            halo?new int[]{0xFF2F7CF6,0xFF2F7CF6}:aerial?new int[]{0xFF2FB457,0xFF34C3A5}
            :nm.contains("当贝")?new int[]{0xFFFF8A2A,0xFFFFB020}
            :nm.contains("沙发")?new int[]{0xFF7C5CFC,0xFFA78BFA}
            :nm.contains("Leanback")?new int[]{0xFF4B5563,0xFF8E9299}
            :nm.contains("FLauncher")?new int[]{0xFF2F7CF6,0xFF34C3A5}
                 :new int[]{0xFF2F7CF6,0xFF34C3A5});
        ig.setCornerRadius(dp(20)); ic.setBackground(ig);
        hr.addView(ic,new LinearLayout.LayoutParams(dp(72),dp(72)));
        LinearLayout tx=new LinearLayout(this); tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(14),0,0,0);
        LinearLayout tr=new LinearLayout(this); tr.setOrientation(LinearLayout.HORIZONTAL);
        tr.setGravity(Gravity.CENTER_VERTICAL);
        tr.addView(tv(card[0][0],20,true));
        final TextView badge=tv("v"+card[1][0],11,true); badge.setTextColor(BLUE);
        badge.setBackground(rounded(0xFFE3EEFF,14)); badge.setPadding(dp(10),dp(4),dp(10),dp(4));
        LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(-2,-2); blp.setMargins(dp(10),0,0,0);
        tr.addView(badge,blp); tx.addView(tr);
        TextView desc=tv(card[0][1],13,false); desc.setTextColor(MUTED); desc.setLineSpacing(dp(2),1f);
        tx.addView(desc);
        hr.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
        c.addView(hr);
        TextView vLabel=tv("选择版本",12,true); vLabel.setTextColor(MUTED);
        c.addView(vLabel,margins(new LinearLayout.LayoutParams(-1,-2),14,8));
        final int[] selVer={1}; final int[] selAfter={2};
        LinearLayout vRow=new LinearLayout(this); vRow.setOrientation(LinearLayout.HORIZONTAL);
        final Button[] vBtns=new Button[card.length-1];
        final TextView note=tv("",13,false); note.setTextColor(MUTED); note.setLineSpacing(dp(2),1f);
        note.setBackground(rounded(GREY,18)); note.setPadding(dp(14),dp(12),dp(14),dp(12));
        for(int i=1;i<card.length;i++){
            final int idx=i;
            String size="";
            java.util.regex.Matcher m=java.util.regex.Pattern.compile("([0-9.]+\\s*(MB|KB))").matcher(card[i][5]);
            if(m.find()) size=m.group(1);
            Button b=btn("v"+card[i][0]+(size.length()>0?"\n"+size:""),
                new View.OnClickListener(){public void onClick(View v){
                    selVer[0]=idx; badge.setText("v"+card[idx][0]);
                    note.setText("v"+card[idx][0]+" 版本说明\n"+card[idx][5]);
                    paintVerChips(vBtns,idx-1);
                }});
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,14);
            vBtns[i-1]=b;
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(58),1);
            if(i>1)lp.setMargins(dp(10),0,0,0);
            vRow.addView(b,lp);
        }
        c.addView(vRow,margins(new LinearLayout.LayoutParams(-1,-2),0,10));
        note.setText("v"+card[1][0]+" 版本说明\n"+card[1][5]);
        paintVerChips(vBtns,0);
        c.addView(note,margins(new LinearLayout.LayoutParams(-1,-2),0,12));
        TextView aLabel=tv("安装后",12,true); aLabel.setTextColor(MUTED); c.addView(aLabel);
        LinearLayout aRow=new LinearLayout(this); aRow.setOrientation(LinearLayout.HORIZONTAL);
        aRow.setBackground(rounded(GREY,20)); aRow.setPadding(dp(5),dp(5),dp(5),dp(5));
        final String[] afterNames={"仅安装","设为默认桌面","开启守护"};
        final Button[] aBtns=new Button[3];
        final TextView aHint=tv("",12,false); aHint.setTextColor(MUTED); aHint.setLineSpacing(dp(2),1f);
        final String[] hints={"安装完成不改默认桌面，之后按主页键自己选。",
            "安装完成后自动设为默认桌面，按主页键直接进新桌面。",
            "安装完成后自动设为默认桌面并启动桌面守护，原厂桌面抢占时会自动切回。"};
        for(int i=0;i<3;i++){
            final int idx=i;
            Button b=btn(afterNames[i],new View.OnClickListener(){public void onClick(View v){
                selAfter[0]=idx; aHint.setText(hints[idx]); paintSeg(aBtns,idx);
            }});
            aBtns[i]=b; aRow.addView(b,new LinearLayout.LayoutParams(0,dp(44),1));
        }
        paintSeg(aBtns,2); aHint.setText(hints[2]);
        c.addView(aRow,margins(new LinearLayout.LayoutParams(-1,-2),8,8));
        c.addView(aHint,margins(new LinearLayout.LayoutParams(-1,-2),0,12));
        Button install=bigBtn("安装并配置",true,new View.OnClickListener(){
            public void onClick(View v){
                String[] ver=card[selVer[0]];
                int after=selAfter[0];
                if(after>0&&"NOT_HOME".equals(ver[4])){
                    toast("这是应用市场不是桌面，只安装，装完打开在里面装桌面");
                    after=0;
                }else if(after>0&&ver[3].length()==0){
                    toast("这个应用不支持自动设默认/守护，装完按主页键自己选");
                    after=0;
                }
                downloadAndInstall(ver[1],ver[2],card[0][0]+" "+ver[0],after,ver[3],ver[4]);
            }});
        c.addView(install,new LinearLayout.LayoutParams(-1,dp(56)));
        return c;
    }
    private void paintVerChips(Button[] bs,int sel){
        for(int i=0;i<bs.length;i++){
            GradientDrawable g=rounded(i==sel?0xFFEAF2FF:GREY,18);
            if(i==sel) g.setStroke(dp(2),BLUE);
            bs[i].setBackground(g); bs[i].setTextColor(i==sel?BLUE:TEXT);
        }
    }
    private void paintSeg(Button[] bs,int sel){
        for(int i=0;i<bs.length;i++){
            bs[i].setBackground(rounded(i==sel?CARD:GREY,16));
            bs[i].setElevation(i==sel?dp(1):0);
            bs[i].setTextColor(i==sel?BLUE:MUTED);
        }
    }

    // ---- 桌面守护 page ----
    private String guardSelComp="";
    private void guardPage(){
        guardSelComp=prefs.getString("guard_comp","");
        if(guardOn&&guardComp.length()>0) guardSelComp=guardComp;
        final LinearLayout c=subCol("桌面守护","HALO GUARD · 常驻 + 去广告",
            isAdbConnected()?"已连接":"未连接",null);
        LinearLayout dark=new LinearLayout(this); dark.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable dg=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{0xFF2F7CF6,0xFF34C3A5});
        dg.setCornerRadius(dp(28)); dark.setBackground(dg); dark.setElevation(dp(2));
        dark.setPadding(dp(20),dp(20),dp(20),dp(20));
        LinearLayout hr=new LinearLayout(this); hr.setOrientation(LinearLayout.HORIZONTAL);
        hr.setGravity(Gravity.CENTER_VERTICAL);
        final TextView ring=tv(guardOn?"●":"○",24,true); ring.setTextColor(0xFFA8C7FA);
        ring.setGravity(Gravity.CENTER); ring.setBackground(rounded(0x33FFFFFF,32));
        hr.addView(ring,new LinearLayout.LayoutParams(dp(64),dp(64)));
        LinearLayout tx=new LinearLayout(this); tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(16),0,0,0);
        final TextView title=tv(guardOn?"桌面守护运行中":"桌面守护未开启",22,true);
        title.setTextColor(Color.WHITE); title.setSingleLine(true); tx.addView(title);
        final TextView sub=tv(guardOn?"每 6 秒巡检一次，手机保持连接":"开启后每 6 秒巡检一次",13,false);
        sub.setTextColor(0xFFC7D8F5); sub.setSingleLine(true); tx.addView(sub);
        hr.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
        dark.addView(hr);
        LinearLayout target=new LinearLayout(this); target.setOrientation(LinearLayout.VERTICAL);
        target.setBackground(rounded(0x33FFFFFF,20)); target.setPadding(dp(16),dp(13),dp(16),dp(13));
        TextView tl=tv("守护目标",12,true); tl.setTextColor(0xFFA8C7FA); target.addView(tl);
        final TextView tvTarget=tv(guardSelComp.length()>0?displayComp(guardSelComp):"尚未选择守护桌面",16,true);
        tvTarget.setTextColor(Color.WHITE); target.addView(tvTarget);
        dark.addView(target,margins(new LinearLayout.LayoutParams(-1,-2),18,0));
        LinearLayout br=new LinearLayout(this); br.setOrientation(LinearLayout.HORIZONTAL);
        final Button sel=btn("选择守护桌面",null);
        sel.setTextColor(Color.WHITE);
        GradientDrawable sg=rounded(0x22FFFFFF,18); sg.setStroke(dp(1),0x66FFFFFF); sel.setBackground(sg);
        LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(0,dp(54),1);
        slp.setMargins(0,0,dp(12),0); br.addView(sel,slp);
        final Button toggle=bigBtn(guardOn?"停止守护":"开启守护",true,null);
        br.addView(toggle,new LinearLayout.LayoutParams(0,dp(54),1));
        dark.addView(br,margins(new LinearLayout.LayoutParams(-1,-2),16,0));
        c.addView(dark);
        if(!isAdbConnected()){
            TextView banner=tv("电视未连接 · 请先到连接页连接",15,true);
            banner.setTextColor(Color.WHITE); banner.setGravity(Gravity.CENTER);
            banner.setBackground(rounded(0xFFFFE1B8,22)); banner.setPadding(dp(16),dp(18),dp(16),dp(18));
            banner.setClickable(true); banner.setOnClickListener(go(1));
            c.addView(banner,margins(new LinearLayout.LayoutParams(-1,-2),14,0));
        }
        c.addView(section("CHECK · 体检","守护体检"));
        final TextView[] hv=new TextView[6];
        boolean conn=isAdbConnected();
        c.addView(kvCardRefs(new String[][]{
            {"默认桌面",conn?"检测中…":"未连接"},
            {"守护服务",guardOn?"运行中":"未运行"},
            {"桌面权限",conn?"检测中…":"未连接"},
            {"无障碍守护",conn?"检测中…":"未连接"},
            {"屏幕常亮",conn?"检测中…":"未连接"},
            {"私有 DNS",conn?"检测中…":"未连接"}},hv));
        final Button refreshCheck=bigBtn("刷新体检",false,null);
        c.addView(refreshCheck,margins(new LinearLayout.LayoutParams(-1,dp(48)),12,0));

        // Health check: async with visible progress, short ADB timeout so
        // a stuck box can't queue taps behind it. Runs on page entry,
        // after picking a target and after toggling guard — the old page
        // only filled rows after a manual tap, so it sat at 未知/未运行
        // even while guard was running.
        final boolean[] checking={false};
        final Runnable refreshHealth=new Runnable(){public void run(){
            hv[1].setText(guardOn
                ? "运行中（"+labelOf(guardPkg.length()>0?guardPkg:compPkg(guardSelComp))+"）"
                : "未运行");
            if(!isAdbConnected()){
                hv[0].setText("未连接"); hv[2].setText("未连接");
                hv[3].setText("未连接"); hv[4].setText("未连接"); hv[5].setText("未连接");
                return;
            }
            if(checking[0]) return;
            checking[0]=true;
            refreshCheck.setEnabled(false); refreshCheck.setText("体检中…");
            hv[0].setText("检测中…"); hv[2].setText("检测中…");
            hv[3].setText("检测中…"); hv[4].setText("检测中…"); hv[5].setText("检测中…");
            new Thread(new Runnable(){public void run(){
                String out=""; String err="";
                try{
                    out=adb.execTimeout(
                        "echo HOME=$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | head -1);"
                        +"echo HOMES=$(cmd package query-activities --components -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tr '\\n' ' ');"
                        +"echo DNS=$(settings get global private_dns_mode) $(settings get global private_dns_specifier);"
                        +"echo STAY=$(settings get global stay_on_while_plugged_in);"
                        +"echo A11Y=$(settings get secure enabled_accessibility_services);"
                        +"echo FOCUS=$(dumpsys window windows 2>/dev/null | grep -m1 mCurrentFocus)",
                        15000);
                }catch(Exception e){ err=String.valueOf(e); }
                final String o=out, er=err;
                // Resolve Chinese names for default/candidate desktops
                // before rendering; known names skip the on-box helper.
                try{
                    List<String> pkgs=new ArrayList<String>();
                    java.util.regex.Matcher m=java.util.regex.Pattern
                        .compile("([a-zA-Z][\\w.]+)/([\\w.$]+)").matcher(pick(o,"HOMES="));
                    while(m.find()) if(!pkgs.contains(m.group(1))) pkgs.add(m.group(1));
                    String home0=pick(o,"HOME=");
                    if(home0.contains("/")) pkgs.add(compPkg(home0.trim().split("\\s+")[0]));
                    if(guardSelComp.length()>0) pkgs.add(compPkg(guardSelComp));
                    List<String> missing=new ArrayList<String>();
                    for(String pkg:pkgs){
                        if(appLabels.containsKey(pkg)) continue;
                        String k=knownLabel(pkg);
                        if(k!=null) appLabels.put(pkg,k); else missing.add(pkg);
                    }
                    if(!missing.isEmpty()&&er.length()==0) fetchAppLabels(missing);
                }catch(Exception ignored){}
                handler.post(new Runnable(){public void run(){
                    checking[0]=false;
                    refreshCheck.setEnabled(true); refreshCheck.setText("刷新体检");
                    hv[1].setText(guardOn
                        ? "运行中（"+labelOf(guardPkg.length()>0?guardPkg:compPkg(guardSelComp))+"）"
                        : "未运行");
                    if(er.length()>0){
                        hv[0].setText("检测失败，点刷新重试");
                        hv[2].setText("检测失败"); hv[3].setText("检测失败");
                        hv[4].setText("检测失败"); hv[5].setText("检测失败");
                        append("[守护体检失败] "+er+"（调试通道 可能断开/超时，先回连接页确认）\n");
                        return;
                    }
                    String home=pick(o,"HOME="),dns=pick(o,"DNS="),
                           stay=pick(o,"STAY="),a11y=pick(o,"A11Y="),focus=pick(o,"FOCUS=");
                    String homeComp="";
                    if(home.contains("/")){
                        String cand=home.trim().split("\\s+")[0];
                        if(cand.matches("[a-zA-Z][\\w.]+/[\\w.$]+")) homeComp=cand;
                    }
                    List<String> comps=new ArrayList<String>();
                    java.util.regex.Matcher m=java.util.regex.Pattern
                        .compile("([a-zA-Z][\\w.]+)/([\\w.$]+)").matcher(pick(o,"HOMES="));
                    while(m.find()){ String comp=m.group(1)+"/"+m.group(2);
                        if(!comps.contains(comp)) comps.add(comp); }
                    // Default-desktop identification fallbacks: some
                    // firmwares return nothing for resolve-activity.
                    if(homeComp.length()>0) hv[0].setText(displayComp(homeComp));
                    else if(comps.size()==1) hv[0].setText(displayComp(comps.get(0))+"\n（唯一桌面）");
                    else{
                        String fg="";
                        for(String comp:comps) if(focus.contains(compPkg(comp))){fg=comp;break;}
                        hv[0].setText(fg.length()>0
                            ? displayComp(fg)+"\n（当前前台，默认未识别）"
                            : comps.isEmpty()?"未识别（没读到桌面列表）"
                                             :"未识别（已装 "+comps.size()+" 个桌面）");
                    }
                    if(guardSelComp.length()==0) hv[2].setText("先选择守护桌面");
                    else if(homeComp.length()>0)
                        hv[2].setText(compPkg(homeComp).equals(compPkg(guardSelComp))
                            ? "已设为默认"
                            : "未设为默认（当前："+labelOf(compPkg(homeComp))+"）");
                    else if(comps.size()==1&&compPkg(comps.get(0)).equals(compPkg(guardSelComp)))
                        hv[2].setText("已设为默认（唯一桌面）");
                    else hv[2].setText("默认未识别，无法确认");
                    hv[3].setText(a11y.length()>4&&!a11y.equals("null")?"已开启":"未开启（可选）");
                    hv[4].setText(stay.length()>0&&!stay.equals("0")&&!stay.equals("null")
                        ? "已开启":"未开启");
                    String dnsT=dns.trim();
                    if(dnsT.length()==0||dnsT.equals("null null")||dnsT.startsWith("opportunistic"))
                        hv[5].setText("自动（未开启私有 DNS）");
                    else if(dnsT.startsWith("hostname"))
                        hv[5].setText(dnsT.substring("hostname".length()).trim());
                    else hv[5].setText(dnsT);
                }});
            }}).start();
        }};
        refreshCheck.setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                if(!adbReady())return;
                refreshHealth.run();
            }});

        sel.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            if(!adbReady())return;
            sel.setEnabled(false); sel.setText("读取中…");
            LinearLayout prog=new LinearLayout(MainActivity.this);
            prog.setOrientation(LinearLayout.HORIZONTAL); prog.setGravity(Gravity.CENTER_VERTICAL);
            prog.setPadding(dp(20),dp(18),dp(20),dp(18));
            prog.addView(new ProgressBar(MainActivity.this));
            TextView pt=tv("读取已装桌面和名称…",14,false); pt.setPadding(dp(14),0,0,0);
            prog.addView(pt);
            final boolean[] progCancelled={false};
            final AlertDialog progDlg=new AlertDialog.Builder(MainActivity.this)
                .setTitle("选择守护桌面").setView(prog).setCancelable(true).create();
            progDlg.setOnCancelListener(new DialogInterface.OnCancelListener(){
                public void onCancel(DialogInterface d){
                    progCancelled[0]=true;
                    sel.setEnabled(true); sel.setText("选择守护桌面");
                }});
            progDlg.show();
            new Thread(new Runnable(){public void run(){
                final List<String> comps=homeComponents();
                try{
                    List<String> missing=new ArrayList<String>();
                    for(String comp:comps){
                        String pkg=compPkg(comp);
                        if(appLabels.containsKey(pkg)) continue;
                        String k=knownLabel(pkg);
                        if(k!=null) appLabels.put(pkg,k); else missing.add(pkg);
                    }
                    if(!missing.isEmpty()) fetchAppLabels(missing);
                }catch(Exception ignored){}
                handler.post(new Runnable(){public void run(){
                    if(progCancelled[0]) return; // 用户已取消，不再弹出列表
                    progDlg.dismiss();
                    sel.setEnabled(true); sel.setText("选择守护桌面");
                    if(comps.isEmpty()){
                        toast("没读到桌面列表（盒子不支持查询或 调试通道 超时），先装个桌面再试");
                        append("[桌面守护] 没读到桌面列表，先装个桌面或回连接页确认 调试通道\n");
                        return;
                    }
                    LinearLayout box=new LinearLayout(MainActivity.this);
                    box.setOrientation(LinearLayout.VERTICAL);
                    box.setPadding(dp(16),dp(6),dp(16),dp(6));
                    ScrollView sv=new ScrollView(MainActivity.this); sv.addView(box);
                    final AlertDialog[] dlg=new AlertDialog[1];
                    for(final String comp:comps){
                        LinearLayout row=new LinearLayout(MainActivity.this);
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setBackground(rounded(GREY,16));
                        row.setPadding(dp(14),dp(12),dp(14),dp(12));
                        row.setClickable(true); row.setFocusable(true);
                        LinearLayout rtx=new LinearLayout(MainActivity.this);
                        rtx.setOrientation(LinearLayout.VERTICAL);
                        TextView nm=tv(labelOf(compPkg(comp)),16,true); rtx.addView(nm);
                        TextView cp=tv(comp,12,false); cp.setTextColor(MUTED); rtx.addView(cp);
                        row.addView(rtx,new LinearLayout.LayoutParams(0,-2,1));
                        if(comp.equals(guardSelComp)){
                            TextView badge=tv(guardOn?"守护中":"当前目标",12,true);
                            badge.setTextColor(BLUE); badge.setBackground(rounded(0xFFE3EEFF,14));
                            badge.setPadding(dp(10),dp(5),dp(10),dp(5)); row.addView(badge);
                        }
                        row.setOnClickListener(new View.OnClickListener(){
                            public void onClick(View v){
                                guardSelComp=comp;
                                prefs.edit().putString("guard_comp",guardSelComp).apply();
                                tvTarget.setText(displayComp(guardSelComp));
                                if(guardOn){ guardComp=comp; guardPkg=compPkg(comp); lastGuardLog=""; }
                                toast("守护目标："+labelOf(compPkg(comp)));
                                if(dlg[0]!=null)dlg[0].dismiss();
                                refreshHealth.run();
                            }});
                        box.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),8,0));
                    }
                    dlg[0]=new AlertDialog.Builder(MainActivity.this)
                        .setTitle("选择守护桌面").setView(sv)
                        .setNegativeButton("取消",null).create();
                    dlg[0].show();
                }});
            }}).start();
        }});
        toggle.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            if(guardOn){
                guardOn=false; handler.removeCallbacks(guardTick);
                title.setText("桌面守护未开启"); ring.setText("○");
                sub.setText("开启后每 6 秒巡检一次"); toggle.setText("开启守护");
                append("[桌面守护] 已停止\n");
                refreshHealth.run(); return;
            }
            if(guardSelComp.length()==0){ toast("先选择守护桌面"); return; }
            if(!adbReady())return;
            guardComp=guardSelComp; guardPkg=compPkg(guardComp); guardOn=true; lastGuardLog="";
            title.setText("桌面守护运行中"); ring.setText("●");
            sub.setText("每 6 秒巡检一次，手机保持连接"); toggle.setText("停止守护");
            append("[桌面守护] 已启动："+labelOf(guardPkg)+"，每 6 秒巡检，手机保持连接\n");
            handler.removeCallbacks(guardTick); handler.post(guardTick);
            refreshHealth.run();
        }});
        // Fill the health rows on entry instead of leaving 未知 placeholders.
        handler.postDelayed(refreshHealth,300);

        LinearLayout adHead=new LinearLayout(this); adHead.setOrientation(LinearLayout.HORIZONTAL);
        adHead.setGravity(Gravity.CENTER_VERTICAL); adHead.setPadding(0,dp(20),0,dp(10));
        adHead.addView(tv("电视去广告",22,true),new LinearLayout.LayoutParams(0,-2,1));
        final TextView adState=tv(prefs.getBoolean("adblock_on",false)?"已启用":"未启用",13,false);
        adState.setTextColor(MUTED); adHead.addView(adState);
        c.addView(adHead);
        LinearLayout adCard=whiteCard();
        TextView adText=tv("停用开机广告 / 系统广告服务，开启去广告私有 DNS，关闭个性化广告跟踪与屏保广告。所有改动都可以一键恢复。",14,false);
        adText.setTextColor(MUTED); adText.setLineSpacing(dp(3),1f); adCard.addView(adText);
        LinearLayout adBtns=new LinearLayout(this); adBtns.setOrientation(LinearLayout.HORIZONTAL);
        Button adOn=bigBtn("一键去广告",true,new View.OnClickListener(){
            public void onClick(View v){ adBlock(true,adState); }});
        LinearLayout.LayoutParams alp=new LinearLayout.LayoutParams(0,dp(54),1);
        alp.setMargins(0,0,dp(10),0); adBtns.addView(adOn,alp);
        adBtns.addView(bigBtn("一键恢复",false,new View.OnClickListener(){
            public void onClick(View v){ adBlock(false,adState); }}),
            new LinearLayout.LayoutParams(0,dp(54),1));
        adCard.addView(adBtns,margins(new LinearLayout.LayoutParams(-1,-2),16,0));
        c.addView(adCard);

        LinearLayout opHead=new LinearLayout(this); opHead.setOrientation(LinearLayout.HORIZONTAL);
        opHead.setGravity(Gravity.CENTER_VERTICAL); opHead.setPadding(0,dp(20),0,dp(10));
        opHead.addView(tv("系统优化",22,true),new LinearLayout.LayoutParams(0,-2,1));
        TextView opTag=tv("可选",13,false); opTag.setTextColor(MUTED); opHead.addView(opTag);
        c.addView(opHead);
        LinearLayout opCard=whiteCard();
        TextView opText=tv("关闭窗口/过渡动画让电视操作更跟手；开启屏幕常亮、关闭屏保、允许未知来源安装，减少电视休眠断连。",14,false);
        opText.setTextColor(MUTED); opText.setLineSpacing(dp(3),1f); opCard.addView(opText);
        LinearLayout opBtns=new LinearLayout(this); opBtns.setOrientation(LinearLayout.HORIZONTAL);
        Button opOn=btn("应用系统优化",new View.OnClickListener(){
            public void onClick(View v){ sysOptimize(true); }});
        opOn.setTextColor(BLUE); opOn.setBackground(rounded(0xFFE3EEFF,18));
        LinearLayout.LayoutParams olp=new LinearLayout.LayoutParams(0,dp(52),1);
        olp.setMargins(0,0,dp(10),0); opBtns.addView(opOn,olp);
        opBtns.addView(bigBtn("恢复系统默认",false,new View.OnClickListener(){
            public void onClick(View v){ sysOptimize(false); }}),
            new LinearLayout.LayoutParams(0,dp(52),1));
        opCard.addView(opBtns,margins(new LinearLayout.LayoutParams(-1,-2),16,0));
        c.addView(opCard);
        TextView note=tv("守护原理：先把目标桌面设为系统默认 HOME，再低频巡检（每 6 秒），电视被原厂桌面抢占或唤醒后仍停在旧桌面时自动把目标桌面切回前台。手机需保持 盒子管家 打开并连着电视，盒子上不常驻。",12,false);
        note.setTextColor(MUTED); note.setLineSpacing(dp(3),1f);
        c.addView(note,margins(new LinearLayout.LayoutParams(-1,-2),16,0));
        showSubScroll(c);
    }
    private String pick(String o,String key){
        for(String line:o.split("\n")) if(line.trim().startsWith(key)) return line.trim().substring(key.length()).trim();
        return "";
    }
    private void adBlock(final boolean on,final TextView state){
        if(!adbReady())return;
        new AlertDialog.Builder(this).setTitle(on?"一键去广告":"恢复广告设置")
        .setMessage(on?"将停用识别到的广告/推广系统服务、开启去广告私有 DNS（dns.adguard-dns.com）、关闭个性化广告与屏保广告。DNS 异常时点「一键恢复」即可。"
                      :"恢复私有 DNS 为自动，并重新启用之前停用的广告服务。")
        .setPositiveButton(on?"去广告":"恢复",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                append("[去广告] "+(on?"执行中…":"恢复中…")+"\n");
                new Thread(new Runnable(){public void run(){
                    try{
                        if(on){
                            List<String> sys=parsePkgs(adb.exec("pm list packages -s"));
                            List<String> hit=new ArrayList<String>();
                            for(String p:sys){
                                String lp=p.toLowerCase();
                                if(corePkg(p)) continue;
                                if(lp.contains(".ad.")||lp.endsWith(".ads")||lp.contains("advert")
                                    ||lp.contains("systemadsolution")||lp.contains(".pushad"))
                                    hit.add(p);
                            }
                            StringBuilder rec=new StringBuilder();
                            for(String p:hit){
                                String o=adb.exec("pm disable-user --user 0 "+p);
                                append("[去广告停用] "+p+" "+o.trim()+"\n"); rec.append(p).append("\n");
                            }
                            prefs.edit().putString("adblock_pkgs",rec.toString()).apply();
                            String o=adb.exec("settings put global private_dns_mode hostname;"
                                +"settings put global private_dns_specifier dns.adguard-dns.com;"
                                +"settings put secure limit_ad_tracking 1;"
                                +"settings put secure screensaver_enabled 0;"
                                +"echo done");
                            append("[去广告] 私有 DNS 已开，停用 "+hit.size()+" 个广告服务 "+o.trim()+"\n");
                        }else{
                            for(String p:prefs.getString("adblock_pkgs","").split("\n"))
                                if(p.trim().length()>0) append("[恢复广告服务] "+p.trim()+" "
                                    +adb.exec("pm enable "+p.trim()).trim()+"\n");
                            adb.exec("settings put global private_dns_mode opportunistic;"
                                +"settings delete global private_dns_specifier;"
                                +"settings put secure limit_ad_tracking 0");
                            append("[去广告] 已恢复\n");
                        }
                        prefs.edit().putBoolean("adblock_on",on).apply();
                        handler.post(new Runnable(){public void run(){
                            state.setText(on?"已启用":"未启用"); toast(on?"去广告已启用":"已恢复");}});
                    }catch(Exception e){append("[去广告失败] "+e+"\n");}
                }}).start();
            }})
        .setNegativeButton("取消",null).show();
    }
    private void sysOptimize(final boolean on){
        if(!adbReady())return;
        String cmd=on
            ? "settings put global window_animation_scale 0;settings put global transition_animation_scale 0;"
              +"settings put global animator_duration_scale 0;settings put global stay_on_while_plugged_in 3;"
              +"settings put system screen_off_timeout 2147483647;settings put secure screensaver_enabled 0;"
              +"settings put secure install_non_market_apps 1;echo optimized"
            : "settings put global window_animation_scale 1;settings put global transition_animation_scale 1;"
              +"settings put global animator_duration_scale 1;settings put global stay_on_while_plugged_in 0;"
              +"settings put system screen_off_timeout 600000;settings put secure screensaver_enabled 1;echo restored";
        shellAsync(cmd,on?"系统优化":"恢复系统默认");
        toast(on?"系统优化命令已发送":"恢复命令已发送");
    }
    // ---- 本机应用 page ----
    private void localAppsPage(){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(BG); c.setPadding(dp(18),dp(14),dp(18),dp(24));
        LinearLayout hr=new LinearLayout(this); hr.setOrientation(LinearLayout.HORIZONTAL);
        hr.setGravity(Gravity.CENTER_VERTICAL);
        Button back=btn("‹",new View.OnClickListener(){public void onClick(View v){closeSub();}});
        back.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,26);
        back.setBackground(rounded(CARD,24)); back.setElevation(dp(1));
        hr.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView title=tv("本机应用",24,true); title.setPadding(dp(14),0,0,0);
        hr.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        final Runnable[] reload=new Runnable[1];
        TextView pill=tv("刷新",12,true); pill.setTextColor(BLUE); pill.setGravity(Gravity.CENTER);
        pill.setBackground(rounded(CARD,18)); pill.setPadding(dp(16),dp(9),dp(16),dp(9));
        pill.setClickable(true);
        pill.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            if(reload[0]!=null)reload[0].run();}});
        hr.addView(pill);
        c.addView(hr,margins(new LinearLayout.LayoutParams(-1,-2),0,14));
        LinearLayout pick=new LinearLayout(this); pick.setOrientation(LinearLayout.HORIZONTAL);
        pick.setGravity(Gravity.CENTER_VERTICAL); pick.setBackground(gradBg());
        pick.setPadding(dp(18),dp(18),dp(18),dp(18)); pick.setClickable(true);
        pick.addView(moduleIcon("install",0x33FFFFFF,Color.WHITE),new LinearLayout.LayoutParams(dp(56),dp(56)));
        LinearLayout ptx=new LinearLayout(this); ptx.setOrientation(LinearLayout.VERTICAL);
        ptx.setPadding(dp(14),0,0,0);
        TextView pt=tv("从手机存储选择 APK",18,true); pt.setTextColor(Color.WHITE); ptx.addView(pt);
        TextView ps=tv("任意安装包文件，选中即开始安装到电视",12,false);
        ps.setTextColor(0xFFF1E9FF); ptx.addView(ps);
        pick.addView(ptx,new LinearLayout.LayoutParams(0,-2,1));
        TextView parr=tv("›",26,false); parr.setTextColor(Color.WHITE); pick.addView(parr);
        pick.setOnClickListener(new View.OnClickListener(){public void onClick(View v){pickApk();}});
        c.addView(pick);
        final EditText search=edit("","搜索手机里的应用名称或包名");
        search.setBackground(rounded(CARD,22));
        c.addView(search,margins(new LinearLayout.LayoutParams(-1,dp(54)),14,0));
        LinearLayout chr=new LinearLayout(this); chr.setOrientation(LinearLayout.HORIZONTAL);
        chr.setGravity(Gravity.CENTER_VERTICAL);
        chr.addView(tv("手机已装应用",18,true),new LinearLayout.LayoutParams(0,-2,1));
        final TextView count=tv("读取中…",12,false); count.setTextColor(MUTED); chr.addView(count);
        c.addView(chr,margins(new LinearLayout.LayoutParams(-1,-2),16,10));
        final List<android.content.pm.ApplicationInfo> all=new ArrayList<android.content.pm.ApplicationInfo>();
        final List<android.content.pm.ApplicationInfo> shown=new ArrayList<android.content.pm.ApplicationInfo>();
        final BaseAdapter adapter=new BaseAdapter(){
            public int getCount(){return shown.size();}
            public Object getItem(int i){return shown.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View cv,ViewGroup parent){
                final android.content.pm.ApplicationInfo ai=shown.get(i);
                LinearLayout row=new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(rounded(CARD,24)); row.setElevation(dp(1));
                row.setPadding(dp(16),dp(14),dp(16),dp(14));
                ImageView iv=new ImageView(MainActivity.this);
                try{iv.setImageDrawable(ai.loadIcon(getPackageManager()));}catch(Exception ignored){}
                row.addView(iv,new LinearLayout.LayoutParams(dp(56),dp(56)));
                LinearLayout tx=new LinearLayout(MainActivity.this); tx.setOrientation(LinearLayout.VERTICAL);
                tx.setPadding(dp(14),0,0,0);
                String label; try{label=String.valueOf(ai.loadLabel(getPackageManager()));}
                catch(Exception e){label=ai.packageName;}
                TextView t=tv(label,16,true); t.setSingleLine(true); tx.addView(t);
                long sz=0; try{sz=new File(ai.sourceDir).length();}catch(Exception ignored){}
                String ver=""; try{ver=getPackageManager().getPackageInfo(ai.packageName,0).versionName;}
                catch(Exception ignored){}
                TextView st=tv(ai.packageName+"\n"+ver+" · "+String.format("%.1f",sz/1048576.0)+" MB",12,false);
                st.setTextColor(MUTED); tx.addView(st);
                row.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
                Button ins=btn("安装",new View.OnClickListener(){
                    public void onClick(View v){installLocalApp(ai);}});
                primary(ins); ins.setBackground(rounded(0xFFF97316,22));
                row.addView(ins,new LinearLayout.LayoutParams(dp(84),dp(46)));
                LinearLayout wrap=new LinearLayout(MainActivity.this);
                wrap.setOrientation(LinearLayout.VERTICAL); wrap.setPadding(0,dp(6),0,dp(6));
                wrap.addView(row); return wrap;
            }
        };
        ListView lv=new ListView(this); lv.setAdapter(adapter); lv.setDividerHeight(0);
        c.addView(lv,new LinearLayout.LayoutParams(-1,0,1));
        final Runnable applyFilter=new Runnable(){public void run(){
            String q=search.getText().toString().trim().toLowerCase(); shown.clear();
            for(android.content.pm.ApplicationInfo ai:all){
                String label=""; try{label=String.valueOf(ai.loadLabel(getPackageManager()));}
                catch(Exception ignored){}
                if(q.length()==0||label.toLowerCase().contains(q)
                    ||ai.packageName.toLowerCase().contains(q)) shown.add(ai);
            }
            count.setText("共 "+shown.size()+" 个 · 点右侧安装到电视");
            adapter.notifyDataSetChanged();
        }};
        search.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int d){}
            public void onTextChanged(CharSequence s,int a,int b,int d){applyFilter.run();}
            public void afterTextChanged(android.text.Editable s){}});
        reload[0]=new Runnable(){public void run(){
            count.setText("读取中…");
            new Thread(new Runnable(){public void run(){
                try{
                    List<android.content.pm.ApplicationInfo> list=getPackageManager().getInstalledApplications(0);
                    final List<android.content.pm.ApplicationInfo> user=new ArrayList<android.content.pm.ApplicationInfo>();
                    for(android.content.pm.ApplicationInfo ai:list){
                        if((ai.flags&android.content.pm.ApplicationInfo.FLAG_SYSTEM)!=0) continue;
                        if(ai.packageName.equals(getPackageName())) continue;
                        user.add(ai);
                    }
                    Collections.sort(user,new Comparator<android.content.pm.ApplicationInfo>(){
                        public int compare(android.content.pm.ApplicationInfo a,android.content.pm.ApplicationInfo b){
                            String la="",lb="";
                            try{la=String.valueOf(a.loadLabel(getPackageManager()));}catch(Exception ignored){}
                            try{lb=String.valueOf(b.loadLabel(getPackageManager()));}catch(Exception ignored){}
                            return la.compareToIgnoreCase(lb);}});
                    handler.post(new Runnable(){public void run(){
                        all.clear(); all.addAll(user); applyFilter.run();}});
                }catch(Exception e){
                    handler.post(new Runnable(){public void run(){count.setText("读取失败："+e);}});
                }
            }}).start();
        }};
        showSub(c);
        reload[0].run();
    }

    // ---- 恢复已卸载 page ----
    private void restorePage(){
        final LinearLayout c=subCol("恢复已卸载应用",null,null,null);
        c.addView(infoCard("这里记录着用「电视精简」和「桌面应急」精简掉的应用。删错了或者电视少了功能，点「装回」就能恢复到电视上；系统不让恢复的会提示失败，不影响其它应用。",CARD,MUTED));
        final LinearLayout body=new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        c.addView(body,margins(new LinearLayout.LayoutParams(-1,-2),16,0));
        final Runnable[] load=new Runnable[1];
        load[0]=new Runnable(){public void run(){
            body.removeAllViews();
            TextView loading=tv(isAdbConnected()?"查找可恢复应用…":"未连接电视，先显示本机精简记录",13,false);
            loading.setTextColor(MUTED); loading.setGravity(Gravity.CENTER);
            body.addView(loading);
            new Thread(new Runnable(){public void run(){
                final List<String> cand=new ArrayList<String>();
                if(isAdbConnected()){
                    try{
                        List<String> all=parsePkgs(adb.exec("pm list packages -u"));
                        List<String> installed=parsePkgs(adb.exec("pm list packages"));
                        for(String p:all) if(!installed.contains(p)) cand.add(p);
                    }catch(Exception e){append("[恢复已卸载] "+e+"\n");}
                }
                for(String p:prefs.getString("slimmed","").split("\n"))
                    if(p.trim().length()>0&&!cand.contains(p.trim())) cand.add(p.trim());
                for(String p:prefs.getString("disabled_home","").split("\n"))
                    if(p.trim().length()>0&&!cand.contains(p.trim())) cand.add(p.trim());
                Collections.sort(cand);
                if(isAdbConnected()&&!cand.isEmpty()) fetchAppLabels(cand);
                handler.post(new Runnable(){public void run(){
                    body.removeAllViews();
                    if(cand.isEmpty()){
                        LinearLayout icWrap=new LinearLayout(MainActivity.this);
                        icWrap.setGravity(Gravity.CENTER);
                        icWrap.addView(moduleIcon("restore",0xFFE3EEFF,BLUE),new LinearLayout.LayoutParams(dp(96),dp(96)));
                        body.addView(icWrap,margins(new LinearLayout.LayoutParams(-1,-2),70,0));
                        TextView t=tv("还没有精简过应用",19,true); t.setGravity(Gravity.CENTER);
                        body.addView(t,margins(new LinearLayout.LayoutParams(-1,-2),20,0));
                        TextView s=tv("在底栏「工具」点「电视精简」勾选不需要的预装应用，删掉后就会出现在这里",13,false);
                        s.setTextColor(MUTED); s.setGravity(Gravity.CENTER); s.setLineSpacing(dp(3),1f);
                        body.addView(s,margins(new LinearLayout.LayoutParams(-1,-2),10,0));
                        return;
                    }
                    final boolean[] checked=new boolean[cand.size()];
                    for(int i=0;i<cand.size();i++){
                        final int idx=i;
                        LinearLayout row=new LinearLayout(MainActivity.this);
                        row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
                        row.setBackground(rounded(CARD,22)); row.setElevation(dp(1));
                        row.setPadding(dp(16),dp(14),dp(16),dp(14));
                        final CheckBox cb=new CheckBox(MainActivity.this);
                        cb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener(){
                            public void onCheckedChanged(CompoundButton b,boolean v){checked[idx]=v;}});
                        row.addView(cb);
                        TextView t=tv(displayPkg(cand.get(i)),14,true); t.setPadding(dp(8),0,0,0);
                        row.addView(t,new LinearLayout.LayoutParams(0,-2,1));
                        row.setClickable(true);
                        row.setOnClickListener(new View.OnClickListener(){
                            public void onClick(View v){cb.setChecked(!cb.isChecked());}});
                        body.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),0,10));
                    }
                    Button restore=bigBtn("装回选中应用",true,new View.OnClickListener(){
                        public void onClick(View v){
                            if(!adbReady())return;
                            final List<String> sel=new ArrayList<String>();
                            for(int i=0;i<cand.size();i++) if(checked[i]) sel.add(cand.get(i));
                            if(sel.isEmpty()){toast("还没选应用");return;}
                            new Thread(new Runnable(){public void run(){
                                for(String p:sel){
                                    try{
                                        String o=adb.exec("cmd package install-existing "+p
                                            +" 2>&1; pm install-existing "+p+" 2>&1; pm enable "+p+" 2>&1");
                                        append("[恢复] "+p+" "+o.trim().replace("\n"," | ")+"\n");
                                    }catch(Exception e){append("[恢复失败] "+p+" "+e+"\n");}
                                }
                                append("[恢复完成]\n");
                                handler.post(new Runnable(){public void run(){
                                    toast("恢复完成"); load[0].run();}});
                            }}).start();
                        }});
                    body.addView(restore,margins(new LinearLayout.LayoutParams(-1,dp(54)),8,0));
                }});
            }}).start();
        }};
        Button refresh=bigBtn("重新查找",false,new View.OnClickListener(){
            public void onClick(View v){load[0].run();}});
        c.addView(refresh,margins(new LinearLayout.LayoutParams(-1,dp(50)),16,0));
        showSubScroll(c);
        load[0].run();
    }

    // ---- 电视精简 page ----
    private final java.util.Set<String> slimHomePkgs=new java.util.HashSet<String>();
    private int slimClass(String p){
        if(corePkg(p)||slimHomePkgs.contains(p)) return 2;
        String lp=p.toLowerCase();
        String[] kw={"ad","push","game","shop","store","video","movie","music","karaoke","k歌",
            "recommend","promo","browser","weather","news","mall","pay","wallet"};
        for(String k:kw) if(lp.contains(k)) return 1;
        return 0;
    }
    private void slimPage(){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(BG); c.setPadding(dp(18),dp(14),dp(18),dp(18));
        LinearLayout sheet=new LinearLayout(this); sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(rounded(CARD,28)); sheet.setElevation(dp(1));
        sheet.setPadding(dp(20),dp(18),dp(20),dp(12));
        LinearLayout hr=new LinearLayout(this); hr.setOrientation(LinearLayout.HORIZONTAL);
        hr.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=tv("电视精简",24,true); title.setSingleLine(true);
        hr.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button x=btn("✕",new View.OnClickListener(){public void onClick(View v){closeSub();}});
        x.setBackground(rounded(GREY,24)); x.setTextColor(MUTED);
        hr.addView(x,new LinearLayout.LayoutParams(dp(48),dp(48)));
        sheet.addView(hr);
        final TextView counts=tv("扫描中…",13,false);
        counts.setTextColor(MUTED); counts.setSingleLine(true);
        counts.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sheet.addView(counts,margins(new LinearLayout.LayoutParams(-1,-2),4,0));
        final int[] filter={0};
        // state: 0=扫描中 1=扫描完成 2=扫描失败 3=未连接
        // 旧版进页先 render 空列表（显示"没有扫描到"）再把 counts 改成
        // "扫描中…"，两个状态同屏矛盾；失败时也不更新界面。
        final int[] state={isAdbConnected()?0:3};
        final String[] errMsg={""};
        final int[] namedCnt={0};
        final Button[] chips=new Button[3];
        LinearLayout chipRow=new LinearLayout(this); chipRow.setOrientation(LinearLayout.HORIZONTAL);
        // 短文案+等宽：旧文案"能删 · 会少个功能 24"在 2:2:1 权重下必截断，
        // 含义放下面 desc 行说明。
        final String[] chipNames={"能删","建议删","全部"};
        final List<String> pkgs=new ArrayList<String>();
        final boolean[] checked=new boolean[10000];
        final LinearLayout listBox=new LinearLayout(this); listBox.setOrientation(LinearLayout.VERTICAL);
        final TextView desc=tv("",13,false); desc.setTextColor(MUTED); desc.setLineSpacing(dp(3),1f);
        final TextView selInfo=tv("还没选应用 · 点整行选中",13,false); selInfo.setTextColor(MUTED);
        selInfo.setSingleLine(true); selInfo.setEllipsize(android.text.TextUtils.TruncateAt.END);
        final Button[] actBtns=new Button[2];
        final Runnable[] render=new Runnable[1];
        final Runnable[] scan=new Runnable[1];
        // 只更新已选计数和按钮可用态，不重建列表（旧版勾选一次整表
        // 重渲染，滚动位置跳回顶部，长列表没法连续勾）
        final Runnable updateSel=new Runnable(){public void run(){
            int sel=0;
            for(int i=0;i<pkgs.size()&&i<checked.length;i++) if(checked[i])sel++;
            selInfo.setText(sel==0?"还没选应用 · 点整行选中":"已选 "+sel+" 个应用");
            for(Button b:actBtns) if(b!=null){
                b.setEnabled(sel>0); b.setAlpha(sel>0?1f:0.45f);
            }
        }};
        render[0]=new Runnable(){public void run(){
            int n0=0,n1=0,n2=0;
            for(int i=0;i<pkgs.size();i++){
                int cl=slimClass(pkgs.get(i));
                if(cl==0)n0++; else if(cl==1)n1++; else n2++;
            }
            if(state[0]==0) counts.setText("正在扫描预装应用…");
            else if(state[0]==3) counts.setText("未连接电视");
            else if(state[0]==2) counts.setText("扫描失败");
            else counts.setText("共 "+pkgs.size()+" 个预装 · 中文名 "+namedCnt[0]+" · 建议删 "+n1+" · 可删 "+n0+" · 锁定 "+n2);
            chips[0].setText(chipNames[0]+" "+n0);
            chips[1].setText(chipNames[1]+" "+n1);
            chips[2].setText(chipNames[2]+" "+pkgs.size());
            desc.setText(filter[0]==0
                ?"能删：影视、商店、投屏、K歌这类厂商自带应用，去掉电视还能用，想用就得重装"
                :filter[0]==1?"建议删：广告、推送、推广类预装，优先精简，删了更清净"
                :"全部预装应用，锁定的是系统核心/桌面（设置、输入法等），不能删");
            for(int i=0;i<3;i++){
                chips[i].setBackground(rounded(i==filter[0]?BLUE:GREY,22));
                chips[i].setTextColor(i==filter[0]?Color.WHITE:TEXT);
                chips[i].setEnabled(state[0]==1);
                chips[i].setAlpha(state[0]==1?1f:0.5f);
            }
            updateSel.run();
            listBox.removeAllViews();
            if(state[0]!=1){
                String head,sub;
                if(state[0]==0){ head="正在扫描…"; sub="读取电视预装应用和中文名，稍等几秒"; }
                else if(state[0]==3){ head="未连接电视"; sub="先回连接页连上 调试通道，再回来精简"; }
                else { head="扫描失败"; sub=errMsg[0].length()>0?errMsg[0]:"确认 调试通道 还连着，再重新扫描"; }
                TextView h=tv(head,17,true);
                h.setTextColor(state[0]==0?TEXT:RED); h.setGravity(Gravity.CENTER);
                listBox.addView(h,margins(new LinearLayout.LayoutParams(-1,-2),70,0));
                TextView s=tv(sub,13,false); s.setTextColor(MUTED); s.setGravity(Gravity.CENTER);
                s.setLineSpacing(dp(3),1f);
                listBox.addView(s,margins(new LinearLayout.LayoutParams(-1,-2),8,0));
                if(state[0]!=0){
                    Button re=bigBtn(state[0]==3?"重新扫描（连好后点）":"重新扫描",true,
                        new View.OnClickListener(){public void onClick(View v){scan[0].run();}});
                    re.setBackground(rounded(BLUE,20));
                    LinearLayout wrap=new LinearLayout(MainActivity.this); wrap.setGravity(Gravity.CENTER);
                    wrap.addView(re,new LinearLayout.LayoutParams(dp(240),dp(54)));
                    listBox.addView(wrap,margins(new LinearLayout.LayoutParams(-1,-2),22,0));
                }
                return;
            }
            if(pkgs.isEmpty()){
                TextView h=tv("没有扫描到预装应用",17,true);
                h.setTextColor(TEXT); h.setGravity(Gravity.CENTER);
                listBox.addView(h,margins(new LinearLayout.LayoutParams(-1,-2),70,0));
                TextView s=tv("这台电视没有可精简的系统预装，或系统不让读取",13,false);
                s.setTextColor(MUTED); s.setGravity(Gravity.CENTER);
                listBox.addView(s,margins(new LinearLayout.LayoutParams(-1,-2),8,0));
                return;
            }
            int shown=0;
            for(int i=0;i<pkgs.size();i++){
                final int idx=i; final String p=pkgs.get(i); final int cl=slimClass(p);
                if(filter[0]==0&&cl!=0) continue;
                if(filter[0]==1&&cl!=1) continue;
                shown++;
                LinearLayout row=new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL); row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(6),dp(11),dp(6),dp(11));
                final CheckBox cb=new CheckBox(MainActivity.this);
                cb.setChecked(checked[idx]); cb.setEnabled(cl!=2);
                cb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener(){
                    public void onCheckedChanged(CompoundButton b,boolean v){
                        checked[idx]=v; updateSel.run();}});
                row.addView(cb);
                LinearLayout tx=new LinearLayout(MainActivity.this); tx.setOrientation(LinearLayout.VERTICAL);
                tx.setPadding(dp(8),0,0,0);
                String nmText=labelOf(p);
                if(nmText.equals(p)) nmText="系统预装应用";
                TextView nm=tv(nmText,14,true); nm.setSingleLine(true);
                nm.setEllipsize(android.text.TextUtils.TruncateAt.END); tx.addView(nm);
                TextView tag=tv(p+" · "+(cl==2?"锁定 · 系统核心/桌面":cl==1?"建议删 · 推广广告":"能删 · 会少个功能"),11,false);
                tag.setSingleLine(true); tag.setEllipsize(android.text.TextUtils.TruncateAt.END);
                tag.setTextColor(cl==2?RED:cl==1?0xFFFF8A2A:MUTED); tx.addView(tag);
                row.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
                if(cl!=2){ row.setClickable(true);
                    row.setOnClickListener(new View.OnClickListener(){
                        public void onClick(View v){cb.setChecked(!cb.isChecked());}}); }
                listBox.addView(row);
                View d=new View(MainActivity.this); d.setBackgroundColor(GREY);
                listBox.addView(d,new LinearLayout.LayoutParams(-1,dp(1)));
            }
            if(shown==0){
                TextView h=tv(filter[0]==1?"这一类没有应用":"这一类没有可删应用",15,true);
                h.setTextColor(MUTED); h.setGravity(Gravity.CENTER);
                listBox.addView(h,margins(new LinearLayout.LayoutParams(-1,-2),60,0));
                TextView s=tv("换上面的「全部」看看完整列表",13,false);
                s.setTextColor(MUTED); s.setGravity(Gravity.CENTER);
                listBox.addView(s,margins(new LinearLayout.LayoutParams(-1,-2),8,0));
            }
        }};
        scan[0]=new Runnable(){public void run(){
            if(!isAdbConnected()){ state[0]=3; pkgs.clear(); render[0].run(); return; }
            state[0]=0; errMsg[0]=""; render[0].run();
            new Thread(new Runnable(){public void run(){
                try{
                    final List<String> list=parsePkgs(adb.exec("pm list packages -s"));
                    // Lock every HOME/launcher package: freezing or
                    // uninstalling the current desktop can black-screen.
                    slimHomePkgs.clear();
                    for(String hc:homeComponents()) slimHomePkgs.add(compPkg(hc));
                    // 先把中文名全部读完（助手+内置对照）再渲染列表，
                    // 不先出包名列表再刷新，避免只看到包名
                    final int named=fetchAppLabels(list);
                    handler.post(new Runnable(){public void run(){
                        namedCnt[0]=named;
                        pkgs.clear(); pkgs.addAll(list);
                        java.util.Arrays.fill(checked,false);
                        state[0]=1; render[0].run();}});
                }catch(final Exception e){
                    append("[电视精简扫描失败] "+e+"\n");
                    handler.post(new Runnable(){public void run(){
                        state[0]=isAdbConnected()?2:3;
                        errMsg[0]=""+e; render[0].run();}});
                }
            }}).start();
        }};
        for(int i=0;i<3;i++){
            final int idx=i;
            chips[i]=btn(chipNames[i],new View.OnClickListener(){
                public void onClick(View v){filter[0]=idx;render[0].run();}});
            chips[i].setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,14);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(44),1);
            if(i>0)lp.setMargins(dp(8),0,0,0);
            chipRow.addView(chips[i],lp);
        }
        sheet.addView(chipRow,margins(new LinearLayout.LayoutParams(-1,-2),14,0));
        sheet.addView(desc,margins(new LinearLayout.LayoutParams(-1,-2),12,0));
        ScrollView listSv=new ScrollView(this); listSv.addView(listBox);
        sheet.addView(listSv,new LinearLayout.LayoutParams(-1,0,1));
        c.addView(sheet,new LinearLayout.LayoutParams(-1,0,1));
        // 底部两行：提示整行在上，两个按钮等宽在下。旧版三者挤一行，
        // 提示只剩几十 dp 宽被压成竖排逐字换行。
        LinearLayout bottom=new LinearLayout(this); bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(dp(4),dp(12),dp(4),0);
        bottom.addView(selInfo,new LinearLayout.LayoutParams(-1,-2));
        LinearLayout btnRow=new LinearLayout(this); btnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button freeze=bigBtn("冻结选中",false,new View.OnClickListener(){
            public void onClick(View v){slimSelected(pkgs,checked,false);}});
        actBtns[0]=freeze;
        LinearLayout.LayoutParams flp=new LinearLayout.LayoutParams(0,dp(54),1);
        flp.setMargins(0,0,dp(10),0); btnRow.addView(freeze,flp);
        Button uninstall=bigBtn("卸载选中",true,new View.OnClickListener(){
            public void onClick(View v){slimSelected(pkgs,checked,true);}});
        uninstall.setBackground(rounded(BLUE,20));
        actBtns[1]=uninstall;
        btnRow.addView(uninstall,new LinearLayout.LayoutParams(0,dp(54),1));
        bottom.addView(btnRow,margins(new LinearLayout.LayoutParams(-1,-2),10,0));
        c.addView(bottom);
        showSub(c);
        scan[0].run();
    }
    private void slimSelected(List<String> pkgs,boolean[] checked,final boolean uninstall){
        final List<String> sel=new ArrayList<String>();
        for(int i=0;i<pkgs.size()&&i<checked.length;i++)
            if(checked[i]&&slimClass(pkgs.get(i))!=2) sel.add(pkgs.get(i));
        if(sel.isEmpty()){toast("还没选应用");return;}
        if(!adbReady())return;
        new AlertDialog.Builder(this).setTitle((uninstall?"卸载":"冻结")+" "+sel.size()+" 个应用？")
        .setMessage(displayPkgList(sel)+"\n\n"+(uninstall
            ?"pm uninstall --user 0，预装包还在系统分区，可在「恢复已卸载」装回。"
            :"冻结是停用不删除，随时可解冻恢复（推荐先冻结试用）。"))
        .setPositiveButton(uninstall?"确认卸载":"确认冻结",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                slimRun(sel,uninstall);
                toast("精简执行中，看连接页终端结果");
            }})
        .setNegativeButton("取消",null).show();
    }

    // ---- 自启管理 page ----
    private void autostartPage(){
        final LinearLayout c=subCol("自启管理",null,null,null);
        LinearLayout card=whiteCard();
        TextView info=tv("把应用的后台运行权限改成「忽略」并顺手强停一次，电视开机和待机时就不会一堆软件在后台偷偷跑。不是卸载，随时可以点「恢复自启」改回来；部分厂商系统可能不生效。",14,false);
        info.setTextColor(MUTED); info.setLineSpacing(dp(3),1f); card.addView(info);
        final boolean[] includeSys={false};
        LinearLayout chipRow=new LinearLayout(this); chipRow.setOrientation(LinearLayout.HORIZONTAL);
        final Button sysChip=btn("包含系统应用：关",null);
        sysChip.setBackground(rounded(GREY,24));
        final TextView disabledCnt=tv("已禁止 0 个",14,true); disabledCnt.setTextColor(MUTED);
        disabledCnt.setGravity(Gravity.CENTER); disabledCnt.setBackground(rounded(GREY,24));
        disabledCnt.setPadding(dp(18),dp(12),dp(18),dp(12));
        LinearLayout.LayoutParams sclp=new LinearLayout.LayoutParams(-2,dp(48));
        sclp.setMargins(0,0,dp(12),0); chipRow.addView(sysChip,sclp);
        chipRow.addView(disabledCnt);
        card.addView(chipRow,margins(new LinearLayout.LayoutParams(-1,-2),16,0));
        c.addView(card);
        final TextView status=tv("",13,false); status.setTextColor(MUTED);
        status.setGravity(Gravity.CENTER);
        c.addView(status,margins(new LinearLayout.LayoutParams(-1,-2),12,4));

        // ListView with recycled rows: the old page inflated one card per
        // app inside a ScrollView and re-ran the whole load (query +
        // label helper) 1.2s after every tap, so 禁止自启 looked dead
        // and scrolling stuttered. Now: render first, labels after;
        // a tap updates only its own row.
        final List<String> pkgs=new ArrayList<String>();
        final Map<String,List<String>> compsByPkg=new HashMap<String,List<String>>();
        final Set<String> busyPkgs=new HashSet<String>();
        final boolean[] byComp={true};
        final int[] loadGen={0};
        final Runnable[] updateCount=new Runnable[1];
        updateCount[0]=new Runnable(){public void run(){
            int dc=0;
            for(String p:prefs.getString("autostart_disabled","").split("\n"))
                if(p.trim().length()>0)dc++;
            disabledCnt.setText("已禁止 "+dc+" 个");
        }};
        final BaseAdapter adapter=new BaseAdapter(){
            public int getCount(){return pkgs.size();}
            public Object getItem(int i){return pkgs.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View convert,ViewGroup parent){
                LinearLayout row; TextView name,st; Button act;
                if(convert==null){
                    row=new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setBackground(rounded(CARD,22)); row.setElevation(dp(1));
                    row.setPadding(dp(16),dp(13),dp(14),dp(13));
                    LinearLayout tx=new LinearLayout(MainActivity.this);
                    tx.setOrientation(LinearLayout.VERTICAL);
                    name=tv("",14,true); name.setTag("nm"); tx.addView(name);
                    st=tv("",11,false); st.setTag("st"); st.setSingleLine(true);
                    st.setEllipsize(android.text.TextUtils.TruncateAt.END); tx.addView(st);
                    row.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
                    act=btn("",null); act.setTag("act");
                    row.addView(act,new LinearLayout.LayoutParams(dp(104),dp(44)));
                    LinearLayout wrap=new LinearLayout(MainActivity.this);
                    wrap.setOrientation(LinearLayout.VERTICAL);
                    wrap.setPadding(0,0,0,dp(10)); wrap.addView(row);
                    convert=wrap;
                }else{
                    row=(LinearLayout)((LinearLayout)convert).getChildAt(0);
                    name=(TextView)row.findViewWithTag("nm");
                    st=(TextView)row.findViewWithTag("st");
                    act=(Button)row.findViewWithTag("act");
                }
                final String pkg=pkgs.get(i);
                final boolean off=("\n"+prefs.getString("autostart_disabled",""))
                    .contains("\n"+pkg+"\n");
                final boolean busy=busyPkgs.contains(pkg);
                name.setText(labelOf(pkg));
                List<String> comps=compsByPkg.get(pkg);
                st.setText(pkg+(busy?" · 处理中…"
                    :off?" · 已禁止自启/后台"
                    :byComp[0]&&comps!=null?" · "+comps.size()+" 个自启组件"
                    :" · 后台运行未限制"));
                st.setTextColor(busy?BLUE:off?RED:MUTED);
                act.setText(busy?"处理中…":off?"恢复自启":"禁止自启");
                act.setEnabled(!busy);
                if(off){act.setTextColor(BLUE);act.setBackground(rounded(0xFFE3EEFF,18));}
                else{act.setTextColor(RED);act.setBackground(rounded(0xFFFFE8E5,18));}
                act.setOnClickListener(new View.OnClickListener(){
                    public void onClick(View v){
                        if(busyPkgs.contains(pkg))return;
                        if(!adbReady())return;
                        // Instant feedback first, ADB work async after.
                        busyPkgs.add(pkg); notifyDataSetChanged();
                        toast((off?"恢复自启：":"禁止自启：")+labelOf(pkg));
                        StringBuilder cmd=new StringBuilder();
                        List<String> cs=compsByPkg.get(pkg);
                        if(byComp[0]&&cs!=null)
                            for(String comp:cs)
                                cmd.append(off?"pm enable ":"pm disable ")
                                   .append(comp).append(" 2>&1;");
                        cmd.append("cmd appops set ").append(pkg)
                           .append(" RUN_IN_BACKGROUND ").append(off?"allow":"ignore").append(" 2>&1;")
                           .append("cmd appops set ").append(pkg)
                           .append(" RUN_ANY_IN_BACKGROUND ").append(off?"allow":"ignore").append(" 2>&1");
                        if(!off) cmd.append(";am force-stop ").append(pkg);
                        execUiTimeout(cmd.toString(),15000,new StrCb(){
                            public void run(String o){
                                busyPkgs.remove(pkg);
                                if("__NOCONN__".equals(o)||o.startsWith("__ERR__")){
                                    toast("操作失败：调试通道 未连接/超时，先回连接页确认");
                                    append("[自启管理失败] "+pkg+" "+o+"\n");
                                    notifyDataSetChanged(); return;
                                }
                                String cur=prefs.getString("autostart_disabled","");
                                if(!off){ if(!("\n"+cur).contains("\n"+pkg+"\n")) cur+=pkg+"\n"; }
                                else cur=("\n"+cur).replace("\n"+pkg+"\n","\n").trim();
                                if(cur.length()>0&&!cur.endsWith("\n"))cur+="\n";
                                prefs.edit().putString("autostart_disabled",cur).apply();
                                append("["+(off?"恢复自启 ":"禁止自启 ")+labelOf(pkg)+"] "
                                    +o.trim().replace("\n"," | ")+"\n");
                                toast((off?"已恢复：":"已禁止：")+labelOf(pkg));
                                updateCount[0].run();
                                notifyDataSetChanged();
                            }});
                    }});
                return convert;
            }
        };
        ListView list=new ListView(this);
        list.setDivider(null); list.setDividerHeight(0);
        list.setAdapter(adapter);
        c.addView(list,new LinearLayout.LayoutParams(-1,0,1));

        final Runnable[] load=new Runnable[1];
        load[0]=new Runnable(){public void run(){
            updateCount[0].run();
            if(!isAdbConnected()){
                pkgs.clear(); compsByPkg.clear(); adapter.notifyDataSetChanged();
                status.setText("读取自启状态失败：未连接设备（连上 调试通道 后点「包含系统应用」或重进本页）");
                status.setTextColor(RED);
                return;
            }
            final int gen=++loadGen[0];
            status.setTextColor(MUTED); status.setText("读取自启列表中…");
            sysChip.setEnabled(false);
            new Thread(new Runnable(){public void run(){
                try{
                    String out=adb.execTimeout(
                        "cmd package query-receivers --components -a android.intent.action.BOOT_COMPLETED 2>&1",
                        15000);
                    Map<String,List<String>> byPkg=new LinkedHashMap<String,List<String>>();
                    java.util.regex.Matcher m=java.util.regex.Pattern
                        .compile("([a-zA-Z][\\w.]+)/([\\w.$]+)").matcher(out);
                    while(m.find()){
                        String pkg=m.group(1), comp=pkg+"/"+m.group(2);
                        if(corePkg(pkg)) continue;
                        if(!includeSys[0]&&(pkg.startsWith("com.android.")
                            ||pkg.startsWith("android."))) continue;
                        List<String> cs=byPkg.get(pkg);
                        if(cs==null){cs=new ArrayList<String>();byPkg.put(pkg,cs);}
                        if(!cs.contains(comp)) cs.add(comp);
                    }
                    final boolean compMode=!byPkg.isEmpty();
                    final List<String> items=new ArrayList<String>();
                    if(compMode) items.addAll(byPkg.keySet());
                    else{
                        items.addAll(parsePkgs(adb.execTimeout("pm list packages -3",15000)));
                        if(includeSys[0])
                            for(String p:parsePkgs(adb.execTimeout("pm list packages -s",15000)))
                                if(!items.contains(p)) items.add(p);
                    }
                    Collections.sort(items,new Comparator<String>(){
                        public int compare(String a,String b){
                            return labelOf(a).compareTo(labelOf(b));}});
                    final Map<String,List<String>> fByPkg=byPkg;
                    handler.post(new Runnable(){public void run(){
                        if(gen!=loadGen[0])return;
                        sysChip.setEnabled(true);
                        byComp[0]=compMode;
                        pkgs.clear(); pkgs.addAll(items);
                        compsByPkg.clear(); compsByPkg.putAll(fByPkg);
                        adapter.notifyDataSetChanged();
                        status.setText(items.isEmpty()?"没有可管理的自启应用"
                            :compMode?"共 "+items.size()+" 个应用（按应用合并自启组件）"
                                     :"盒子不支持查自启组件，改按应用限制后台运行，共 "+items.size()+" 个");
                    }});
                    // Chinese names after first render, update in place.
                    List<String> missing=new ArrayList<String>();
                    for(String pkg:items){
                        if(appLabels.containsKey(pkg)) continue;
                        String k=knownLabel(pkg);
                        if(k!=null) appLabels.put(pkg,k); else missing.add(pkg);
                    }
                    if(!missing.isEmpty()){
                        fetchAppLabels(missing);
                        handler.post(new Runnable(){public void run(){
                            if(gen==loadGen[0]) adapter.notifyDataSetChanged();
                        }});
                    }
                }catch(final Exception e){
                    handler.post(new Runnable(){public void run(){
                        if(gen!=loadGen[0])return;
                        sysChip.setEnabled(true);
                        status.setTextColor(RED);
                        status.setText("读取失败：调试通道 超时/断开，先回连接页确认再重进本页");
                    }});
                    append("[自启管理失败] "+e+"\n");
                }
            }}).start();
        }};
        sysChip.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            includeSys[0]=!includeSys[0];
            sysChip.setText("包含系统应用："+(includeSys[0]?"开":"关"));
            load[0].run();
        }});
        showSub(c);
        load[0].run();
    }

    // ---- 桌面应急 page ----
    private void emergencyPage(){
        final LinearLayout c=subCol("桌面应急",null,null,null);
        LinearLayout warn=new LinearLayout(this); warn.setOrientation(LinearLayout.VERTICAL);
        warn.setBackground(rounded(0xFFFFE8E5,24)); warn.setPadding(dp(18),dp(16),dp(18),dp(16));
        TextView wt=tv("高风险操作 · 只在桌面坏了的时候用",16,true); wt.setTextColor(RED); warn.addView(wt);
        TextView wb=tv("停用原厂桌面之前，请确认电视上已经装好第三方桌面，否则可能黑屏。真黑屏了也别慌：重新打开本应用点「一键还原桌面」即可恢复；或者用 U 盘在电视上装个桌面也能救回。",14,false);
        wb.setTextColor(adaptFg(0xFFB3261E)); wb.setLineSpacing(dp(3),1f);
        warn.addView(wb,margins(new LinearLayout.LayoutParams(-1,-2),8,0));
        c.addView(warn);
        final LinearLayout body=new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        c.addView(body,margins(new LinearLayout.LayoutParams(-1,-2),16,0));
        final Runnable[] load=new Runnable[1];
        load[0]=new Runnable(){public void run(){
            body.removeAllViews();
            LinearLayout card=whiteCard();
            LinearLayout hr=new LinearLayout(MainActivity.this); hr.setOrientation(LinearLayout.HORIZONTAL);
            hr.setGravity(Gravity.CENTER_VERTICAL);
            hr.addView(tv("当前默认桌面",17,true),new LinearLayout.LayoutParams(0,-2,1));
            final TextView third=tv("第三方桌面：读取中",12,true); third.setTextColor(0xFFFF8A2A);
            hr.addView(third); card.addView(hr);
            final TextView curTv=tv(isAdbConnected()?"读取中…":"未识别到（可能没连上电视）",17,true);
            card.addView(curTv,margins(new LinearLayout.LayoutParams(-1,-2),12,0));
            TextView advice=tv("建议先装好第三方桌面并设为默认，装好再停用原厂桌面更稳。",13,true);
            advice.setTextColor(0xFFFF8A2A); advice.setLineSpacing(dp(3),1f);
            card.addView(advice,margins(new LinearLayout.LayoutParams(-1,-2),10,0));
            final List<String> comps=new ArrayList<String>();
            final String[] cur={""};
            Button disableBtn=bigBtn("停用原厂桌面",true,new View.OnClickListener(){
                public void onClick(View v){
                    if(!adbReady())return;
                    if(comps.size()<2){toast("只有一个桌面，不能停用，会黑屏");return;}
                    // Let the user pick WHICH desktop to disable. The old
                    // code always disabled the current default, which after
                    // following this page's own advice (set the new desktop
                    // as default first) disabled the NEW desktop instead.
                    final String curPkg=cur[0].length()>0?compPkg(cur[0].trim().split("\\s+")[0]):"";
                    final String[] labels=new String[comps.size()];
                    for(int i=0;i<comps.size();i++)
                        labels[i]=displayComp(comps.get(i))+(compPkg(comps.get(i)).equals(curPkg)?"（当前默认）":"");
                    new AlertDialog.Builder(MainActivity.this).setTitle("停用哪个桌面？")
                    .setItems(labels,new DialogInterface.OnClickListener(){
                        public void onClick(DialogInterface d,int w){
                            final String tp=compPkg(comps.get(w));
                            new AlertDialog.Builder(MainActivity.this).setTitle("停用 "+tp+"？")
                            .setMessage("停用只是冻结，没有删除。先确认另一个桌面能正常打开。恢复：本页「一键还原桌面」。")
                            .setPositiveButton("确认停用",new DialogInterface.OnClickListener(){
                                public void onClick(DialogInterface dd,int ww){
                                    shellAsync("pm disable-user --user 0 "+tp+"; input keyevent 3","停用桌面 "+tp);
                                    String rec=prefs.getString("disabled_home","");
                                    if(!("\n"+rec).contains("\n"+tp+"\n")) rec+=tp+"\n";
                                    prefs.edit().putString("disabled_home",rec).apply();
                                    handler.postDelayed(new Runnable(){public void run(){load[0].run();}},1500);
                                }})
                            .setNegativeButton("取消",null).show();
                        }})
                    .setNegativeButton("取消",null).show();
                }});
            disableBtn.setBackground(rounded(0xFFB9C6D6,20));
            card.addView(disableBtn,margins(new LinearLayout.LayoutParams(-1,dp(56)),16,0));
            String dis=prefs.getString("disabled_home","").trim();
            Button restoreBtn=bigBtn(dis.length()>0?"一键还原桌面":"一键还原桌面（暂无可还原）",true,
                new View.OnClickListener(){public void onClick(View v){
                    if(!adbReady())return;
                    String rec=prefs.getString("disabled_home","");
                    if(rec.trim().length()==0){toast("暂无可还原的桌面");return;}
                    StringBuilder cmd=new StringBuilder();
                    for(String p:rec.split("\n")) if(p.trim().length()>0)
                        cmd.append("pm enable ").append(p.trim()).append(" 2>&1;");
                    cmd.append("input keyevent 3");
                    // Clear the record only after the command ran; clearing
                    // first lost the restore list forever on failure.
                    execUi(cmd.toString(),new StrCb(){public void run(String o){
                        if("__NOCONN__".equals(o)){toast("未连接，还原记录已保留");return;}
                        append("[一键还原桌面] "+o.trim().replace("\n"," | ")+"\n");
                        prefs.edit().putString("disabled_home","").apply();
                        load[0].run();
                    }});
                }});
            restoreBtn.setBackground(rounded(0xFFB9C6D6,20));
            card.addView(restoreBtn,margins(new LinearLayout.LayoutParams(-1,dp(56)),12,0));
            body.addView(card);
            LinearLayout disCard=whiteCard();
            disCard.addView(tv("已停用的原厂桌面",17,true));
            TextView disText=tv(dis.length()>0?dis.replace("\n","、")
                :"没有。停用过的原厂桌面会记录在这里，方便随时装回去。",13,false);
            disText.setTextColor(MUTED); disText.setLineSpacing(dp(3),1f);
            disCard.addView(disText,margins(new LinearLayout.LayoutParams(-1,-2),10,0));
            if(comps!=null){}
            body.addView(disCard,margins(new LinearLayout.LayoutParams(-1,-2),14,0));
            TextView note=tv("说明：「停用」只是把原厂桌面冻结，没有删除；「还原」会重新启用并按主页键切回。",12,false);
            note.setTextColor(MUTED); note.setLineSpacing(dp(3),1f);
            body.addView(note,margins(new LinearLayout.LayoutParams(-1,-2),16,0));
            Button reload=bigBtn("重新读取",false,new View.OnClickListener(){
                public void onClick(View v){load[0].run();}});
            body.addView(reload,margins(new LinearLayout.LayoutParams(-1,dp(50)),14,0));
            if(isAdbConnected()){
                new Thread(new Runnable(){public void run(){
                    try{
                        final String curOut=adb.exec("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>&1").trim();
                        final List<String> hc=homeComponents();
                        List<String> labelPkgs=new ArrayList<String>();
                        for(String comp:hc) labelPkgs.add(compPkg(comp));
                        if(curOut.length()>0) labelPkgs.add(compPkg(curOut.trim().split("\\s+")[0]));
                        fetchAppLabels(labelPkgs);
                        handler.post(new Runnable(){public void run(){
                            cur[0]=curOut; comps.clear(); comps.addAll(hc);
                            curTv.setText(curOut.length()>0?displayComp(curOut.trim().split("\\s+")[0]):"未识别到");
                            third.setText("已装桌面："+hc.size()+" 个");
                        }});
                    }catch(Exception e){append("[桌面应急] "+e+"\n");}
                }}).start();
            }else third.setText("第三方桌面：未连接");
        }};
        showSubScroll(c);
        load[0].run();
    }

    // ---- 传输通道体检 page ----
    private void channelPage(){
        final LinearLayout c=subCol("传输通道体检",null,null,null);
        LinearLayout head=whiteCard();
        head.addView(tv("七条通道一次测完",22,true));
        TextView sub=tv("检查 调试会话、Shell、包管理、文件读写、截屏、按键注入是否可用",13,false);
        sub.setTextColor(MUTED); sub.setLineSpacing(dp(3),1f);
        head.addView(sub,margins(new LinearLayout.LayoutParams(-1,-2),8,0));
        final String[][] channels={
            {"调试会话","手机和电视的调试连接是否在线"},
            {"Shell 通道","在电视上执行命令，一切功能的基础"},
            {"属性读取","读取电视型号与 Android 版本"},
            {"包管理通道","列出电视上已安装的应用"},
            {"文件读写通道","往电视临时目录写入文件再删除"},
            {"截屏通道","抓一张电视当前的画面"},
            {"按键注入通道","模拟遥控器按键，确认能遥控电视"}};
        final TextView[] dots=new TextView[7];
        final TextView[] states=new TextView[7];
        final Button start=bigBtn("开始体检",true,null);
        start.setBackground(rounded(BLUE,20));
        head.addView(start,margins(new LinearLayout.LayoutParams(-1,dp(58)),16,0));
        c.addView(head);
        for(int i=0;i<7;i++){
            LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(rounded(CARD,24)); row.setElevation(dp(1));
            row.setPadding(dp(18),dp(16),dp(18),dp(16));
            TextView dot=tv("●",14,false); dot.setTextColor(0xFFC4C9D1); dot.setGravity(Gravity.CENTER);
            dot.setBackground(rounded(GREY,24));
            dots[i]=dot; row.addView(dot,new LinearLayout.LayoutParams(dp(48),dp(48)));
            LinearLayout tx=new LinearLayout(this); tx.setOrientation(LinearLayout.VERTICAL);
            tx.setPadding(dp(16),0,0,0);
            tx.addView(tv(channels[i][0],17,true));
            TextView st=tv(channels[i][1],13,false); st.setTextColor(MUTED); tx.addView(st);
            states[i]=st;
            row.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
            c.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),12,0));
        }
        final TextView report=tv("",12,false); report.setTextColor(MUTED);
        c.addView(report,margins(new LinearLayout.LayoutParams(-1,-2),16,0));
        start.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
            start.setEnabled(false); start.setText("体检中…");
            for(int i=0;i<7;i++){dots[i].setTextColor(0xFFFF8A2A);states[i].setText(channels[i][1]+" · 测试中…");}
            new Thread(new Runnable(){public void run(){
                final String[] results=new String[7];
                final boolean[] oks=new boolean[7];
                try{ oks[0]=isAdbConnected(); results[0]=oks[0]?"在线":"未连接，先去连接页连 调试通道";
                }catch(Exception e){results[0]=""+e;}
                try{ String o=adbExecSafe("echo __ok__"); oks[1]=o.contains("__ok__");
                    results[1]=oks[1]?"命令可执行":"异常 "+o.trim();
                }catch(Exception e){results[1]="不通 "+e.getMessage();}
                try{ String o=adbExecSafe("getprop ro.product.model; getprop ro.build.version.release");
                    oks[2]=o.trim().length()>0; results[2]=o.trim().replace("\n"," · Android ");
                }catch(Exception e){results[2]="不通 "+e.getMessage();}
                try{ String o=adbExecSafe("pm list packages | head -3");
                    oks[3]=o.contains("package:"); results[3]=oks[3]?"可列出应用":"异常 "+o.trim();
                }catch(Exception e){results[3]="不通 "+e.getMessage();}
                try{ byte[] data="nettool-channel-test".getBytes("UTF-8");
                    adbPushSafe(new ByteArrayInputStream(data),"/data/local/tmp/nettool_test.txt",data.length);
                    String o=adbExecSafe("cat /data/local/tmp/nettool_test.txt; rm /data/local/tmp/nettool_test.txt");
                    oks[4]=o.contains("nettool-channel-test"); results[4]=oks[4]?"写入/读回/删除正常":"异常 "+o.trim();
                }catch(Exception e){results[4]="不通 "+e.getMessage();}
                try{ String o=adbExecSafe("screencap -p /data/local/tmp/nettool_test.png 2>&1; ls -l /data/local/tmp/nettool_test.png");
                    oks[5]=o.contains("nettool_test.png")&&!o.contains("No such");
                    results[5]=oks[5]?"截屏正常":"不通 "+o.trim();
                }catch(Exception e){results[5]="不通 "+e.getMessage();}
                try{ String o=adbExecSafe("input keyevent 0 2>&1; echo __key__");
                    oks[6]=o.contains("__key__"); results[6]=oks[6]?"按键可注入":"异常 "+o.trim();
                }catch(Exception e){results[6]="不通 "+e.getMessage();}
                handler.post(new Runnable(){public void run(){
                    int pass=0;
                    StringBuilder sb=new StringBuilder();
                    for(int i=0;i<7;i++){
                        dots[i].setTextColor(oks[i]?GREEN:RED);
                        states[i].setText((oks[i]?"通 · ":"不通 · ")+results[i]);
                        if(oks[i])pass++;
                        sb.append(channels[i][0]).append("：").append(oks[i]?"通":"不通")
                          .append(" ").append(results[i]).append("\n");
                    }
                    report.setText("体检完成："+pass+"/7 通\n"+sb);
                    append("[通道体检] "+pass+"/7 通\n"+sb);
                    start.setEnabled(true); start.setText("重新体检");
                }});
            }}).start();
        }});
        showSubScroll(c);
    }
    // ---- 虚拟遥控器 page ----
    private int tvW=1920,tvH=1080;
    private void fetchScreenshot(final ImageView iv,final TextView hint,final byte[][] holder){
        if(!isAdbConnected()){ if(hint!=null)hint.setText("未连接电视，连接后点刷新看画面"); return; }
        if(hint!=null)hint.setText("截取画面中…");
        new Thread(new Runnable(){public void run(){
            try{
                final byte[] png=fetchPng();
                final Bitmap bmp=BitmapFactory.decodeByteArray(png,0,png.length);
                if(bmp==null) throw new IOException("解析失败");
                if(holder!=null)holder[0]=png;
                tvW=bmp.getWidth(); tvH=bmp.getHeight();
                handler.post(new Runnable(){public void run(){
                    iv.setImageBitmap(bmp);
                    if(hint!=null)hint.setText("电视画面 "+bmp.getWidth()+"x"+bmp.getHeight()+" · 点刷新更新");
                }});
            }catch(Exception e){
                handler.post(new Runnable(){public void run(){
                    if(hint!=null)hint.setText("截图失败："+e.getMessage());}});
                append("[截图失败] "+e+"\n");
            }
        }}).start();
    }
    private GradientDrawable remoteBg(int color,int radiusDp,int strokeColor){
        GradientDrawable g=new GradientDrawable(); g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        if(strokeColor!=0) g.setStroke(dp(1),strokeColor);
        return g;
    }
    private Button remoteKey(String label,final int code){
        Button b=btn(label,new View.OnClickListener(){public void onClick(View v){
            v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
            if(!isAdbConnected()){toast("未连接电视，先去连接页连调试通道");return;}
            shellAsync("input keyevent "+code,label);}});
        b.setTextColor(Color.WHITE);
        android.graphics.drawable.StateListDrawable st=new android.graphics.drawable.StateListDrawable();
        st.addState(new int[]{android.R.attr.state_pressed},remoteBg(0xFF4A5058,20,0xFF5B636E));
        st.addState(new int[]{},remoteBg(0xFF33373E,20,0xFF454B54));
        b.setBackground(st);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,14);
        return b;
    }
    private LinearLayout remoteRow(Button[] btns,int heightDp){
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        for(int i=0;i<btns.length;i++){
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(heightDp),1);
            if(i>0)lp.setMargins(dp(10),0,0,0);
            row.addView(btns[i],lp);
        }
        return row;
    }
    private void remotePage(){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xFF23262B,0xFF1A1C20});
        c.setBackground(bg); c.setPadding(dp(18),dp(14),dp(18),dp(24));
        LinearLayout hr=new LinearLayout(this); hr.setOrientation(LinearLayout.HORIZONTAL);
        hr.setGravity(Gravity.CENTER_VERTICAL);
        Button back=btn("‹",new View.OnClickListener(){public void onClick(View v){closeSub();}});
        back.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,26);
        back.setTextColor(Color.WHITE); back.setBackground(rounded(0xFF3A3F47,24));
        hr.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        LinearLayout tx=new LinearLayout(this); tx.setOrientation(LinearLayout.VERTICAL);
        tx.setPadding(dp(14),0,0,0);
        TextView t=tv("虚拟遥控器",22,true); t.setTextColor(Color.WHITE); tx.addView(t);
        TextView st=tv(isAdbConnected()?"已连接电视":"未连接电视 · 先去连接页连 调试通道",12,false);
        st.setTextColor(0xFFA8C7FA); tx.addView(st);
        hr.addView(tx,new LinearLayout.LayoutParams(0,-2,1));
        c.addView(hr,margins(new LinearLayout.LayoutParams(-1,-2),0,14));
        // screen area (screenshot refresh instead of mirroring)
        FrameLayout screen=new FrameLayout(this);
        screen.setBackground(rounded(0xFF14161A,24));
        final ImageView iv=new ImageView(this); iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        screen.addView(iv,new FrameLayout.LayoutParams(-1,-1));
        final TextView hint=tv("电视画面 · 点右下刷新",12,false);
        hint.setTextColor(0xFFA8C7FA); hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(12),dp(8),dp(12),dp(8));
        FrameLayout.LayoutParams hlp=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
        hlp.setMargins(0,0,0,dp(8)); screen.addView(hint,hlp);
        Button refresh=btn("↻ 刷新画面",new View.OnClickListener(){
            public void onClick(View v){fetchScreenshot(iv,hint,null);}});
        refresh.setTextColor(Color.WHITE); refresh.setBackground(rounded(0xCC0E6B5C,18));
        FrameLayout.LayoutParams rlp=new FrameLayout.LayoutParams(-2,dp(40),Gravity.BOTTOM|Gravity.END);
        rlp.setMargins(0,0,dp(10),dp(10)); screen.addView(refresh,rlp);
        c.addView(screen,new LinearLayout.LayoutParams(-1,dp(210)));
        // remote body (dark handset shell, same in light/dark mode)
        LinearLayout body=new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bodyBg=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xFF2E3238,0xFF1E2126});
        bodyBg.setCornerRadius(dp(40)); bodyBg.setStroke(dp(1),0xFF454B54);
        body.setBackground(bodyBg); body.setElevation(dp(6));
        body.setPadding(dp(18),dp(16),dp(18),dp(20));
        TextView brand=tv("盒子管家 · REMOTE",11,true);
        brand.setTextColor(0xFF8B939E); brand.setGravity(Gravity.CENTER);
        brand.setLetterSpacing(0.18f); body.addView(brand);
        // tabs
        final LinearLayout keyBox=new LinearLayout(this); keyBox.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout touchBox=new LinearLayout(this); touchBox.setOrientation(LinearLayout.VERTICAL);
        touchBox.setVisibility(View.GONE);
        LinearLayout tabs=new LinearLayout(this); tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(rounded(0xFF3A3F47,20)); tabs.setPadding(dp(5),dp(5),dp(5),dp(5));
        final Button[] tabBtns=new Button[2];
        String[] tabNames={"按键遥控","触摸遥控"};
        for(int i=0;i<2;i++){
            final int idx=i;
            tabBtns[i]=btn(tabNames[i],new View.OnClickListener(){public void onClick(View v){
                keyBox.setVisibility(idx==0?View.VISIBLE:View.GONE);
                touchBox.setVisibility(idx==1?View.VISIBLE:View.GONE);
                for(int j=0;j<2;j++){
                    tabBtns[j].setBackground(rounded(j==idx?BLUE:0xFF3A3F47,16));
                    tabBtns[j].setTextColor(j==idx?Color.WHITE:0xFFA8C7FA);
                }
            }});
            tabs.addView(tabBtns[i],new LinearLayout.LayoutParams(0,dp(46),1));
        }
        tabBtns[0].setBackground(rounded(BLUE,16)); tabBtns[0].setTextColor(Color.WHITE);
        tabBtns[1].setBackground(rounded(0xFF3A3F47,16)); tabBtns[1].setTextColor(0xFFA8C7FA);
        body.addView(tabs,margins(new LinearLayout.LayoutParams(-1,-2),12,0));
        // top row: red power + wake/sleep/source, like a real handset
        LinearLayout topRow=new LinearLayout(this); topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        Button powerBtn=remoteKey("电源",26);
        powerBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,15);
        powerBtn.setContentDescription("电源");
        android.graphics.drawable.StateListDrawable pst=new android.graphics.drawable.StateListDrawable();
        pst.addState(new int[]{android.R.attr.state_pressed},remoteBg(0xFFC62828,28,0xFFE57373));
        pst.addState(new int[]{},remoteBg(0xFFB3261E,28,0xFFD32F2F));
        powerBtn.setBackground(pst);
        topRow.addView(powerBtn,new LinearLayout.LayoutParams(dp(56),dp(56)));
        String[][] pw={{"唤醒","224"},{"休眠","223"},{"信源","178"}};
        for(int i=0;i<pw.length;i++){
            Button b=remoteKey(pw[i][0],Integer.parseInt(pw[i][1]));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(48),1);
            lp.setMargins(dp(10),0,0,0); topRow.addView(b,lp);
        }
        keyBox.addView(topRow,margins(new LinearLayout.LayoutParams(-1,-2),16,0));
        // back / home / menu
        Button homeBtn=remoteKey("主页",3);
        homeBtn.setBackground(remoteBg(BLUE,20,0xFF5AA2FF));
        keyBox.addView(remoteRow(new Button[]{remoteKey("返回",4),homeBtn,remoteKey("菜单",82)},52),
            margins(new LinearLayout.LayoutParams(-1,-2),12,0));
        // circular dpad with centre OK
        FrameLayout dpad=new FrameLayout(this);
        TextView disc=tv("",14,false); disc.setBackground(remoteBg(0xFF262A30,140,0xFF454B54));
        FrameLayout.LayoutParams dlp=new FrameLayout.LayoutParams(dp(272),dp(272),Gravity.CENTER);
        dpad.addView(disc,dlp);
        Button ok=remoteKey("确定",23);
        ok.setBackground(remoteBg(BLUE,48,0xFF5AA2FF));
        ok.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,18);
        FrameLayout.LayoutParams okLp=new FrameLayout.LayoutParams(dp(96),dp(96),Gravity.CENTER);
        dpad.addView(ok,okLp);
        Object[][] dirs={{"▲",19,Gravity.TOP|Gravity.CENTER_HORIZONTAL,0,14},
            {"▼",20,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL,0,-14},
            {"◀",21,Gravity.START|Gravity.CENTER_VERTICAL,14,0},
            {"▶",22,Gravity.END|Gravity.CENTER_VERTICAL,-14,0}};
        for(Object[] d:dirs){
            Button b=remoteKey((String)d[0],(Integer)d[1]);
            b.setBackground(remoteBg(Color.TRANSPARENT,36,0));
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,22);
            FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(dp(72),dp(72),(Integer)d[2]);
            lp.setMargins(dp((Integer)d[3]),dp((Integer)d[4]),dp(-(Integer)d[3]),dp(-(Integer)d[4]));
            dpad.addView(b,lp);
        }
        keyBox.addView(dpad,margins(new LinearLayout.LayoutParams(-1,dp(292)),12,0));
        // volume / channel rockers with mute+settings in the middle
        LinearLayout rockers=new LinearLayout(this); rockers.setOrientation(LinearLayout.HORIZONTAL);
        String[][] rockerDefs={{"音量","音量+","24","音量-","25"},{"频道","频道+","166","频道-","167"}};
        for(int r=0;r<2;r++){
            LinearLayout rocker=new LinearLayout(this); rocker.setOrientation(LinearLayout.VERTICAL);
            rocker.setBackground(remoteBg(0xFF262A30,28,0xFF454B54));
            rocker.setPadding(dp(6),dp(6),dp(6),dp(6));
            Button up=remoteKey("+",Integer.parseInt(rockerDefs[r][2]));
            up.setContentDescription(rockerDefs[r][1]);
            up.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,20);
            rocker.addView(up,new LinearLayout.LayoutParams(-1,dp(52)));
            TextView lab=tv(rockerDefs[r][0],12,true); lab.setTextColor(0xFFB9C0CC);
            lab.setGravity(Gravity.CENTER); lab.setPadding(0,dp(4),0,dp(4));
            rocker.addView(lab);
            Button dn=remoteKey("−",Integer.parseInt(rockerDefs[r][4]));
            dn.setContentDescription(rockerDefs[r][3]);
            dn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,20);
            rocker.addView(dn,new LinearLayout.LayoutParams(-1,dp(52)));
            LinearLayout.LayoutParams rlp2=new LinearLayout.LayoutParams(0,-2,1);
            if(r>0)rlp2.setMargins(dp(12),0,0,0);
            if(r==1){
                LinearLayout mid=new LinearLayout(this); mid.setOrientation(LinearLayout.VERTICAL);
                mid.addView(remoteKey("静音",164),new LinearLayout.LayoutParams(-1,dp(64)));
                Button setBtn=remoteKey("设置",176);
                LinearLayout.LayoutParams slp2=new LinearLayout.LayoutParams(-1,dp(64));
                slp2.setMargins(0,dp(12),0,0); mid.addView(setBtn,slp2);
                LinearLayout.LayoutParams mlp=new LinearLayout.LayoutParams(0,-2,1);
                mlp.setMargins(dp(12),0,0,0); rockers.addView(mid,mlp);
            }
            rockers.addView(rocker,rlp2);
        }
        keyBox.addView(rockers,margins(new LinearLayout.LayoutParams(-1,-2),12,0));
        // playback row
        keyBox.addView(remoteRow(new Button[]{remoteKey("快退",89),remoteKey("播放/暂停",85),remoteKey("快进",90)},52),
            margins(new LinearLayout.LayoutParams(-1,-2),12,0));
        // numeric keypad
        TextView numLab=tv("数字键",12,true); numLab.setTextColor(0xFF8B939E);
        numLab.setGravity(Gravity.CENTER);
        keyBox.addView(numLab,margins(new LinearLayout.LayoutParams(-1,-2),16,0));
        String[][] nums={{"1","8"},{"2","9"},{"3","10"},{"4","11"},{"5","12"},{"6","13"},
            {"7","14"},{"8","15"},{"9","16"},{"删除","67"},{"0","7"},{".","56"}};
        for(int r=0;r<4;r++){
            Button[] rowBtns=new Button[3];
            for(int i=0;i<3;i++){
                rowBtns[i]=remoteKey(nums[r*3+i][0],Integer.parseInt(nums[r*3+i][1]));
                rowBtns[i].setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,18);
            }
            keyBox.addView(remoteRow(rowBtns,52),margins(new LinearLayout.LayoutParams(-1,-2),10,0));
        }
        body.addView(keyBox);
        // touch pad
        TextView touchHint=tv("在下面区域滑动 = 电视上滑动，轻点 = 点击对应位置",13,false);
        touchHint.setTextColor(0xFFA8C7FA); touchHint.setGravity(Gravity.CENTER);
        touchBox.addView(touchHint,margins(new LinearLayout.LayoutParams(-1,-2),16,0));
        final TextView pad=tv("触 摸 区",20,true);
        pad.setTextColor(0xFF9AA3AF); pad.setGravity(Gravity.CENTER);
        pad.setBackground(rounded(0xFF2B2F36,28));
        final float[] down=new float[2]; final long[] downT={0};
        pad.setOnTouchListener(new View.OnTouchListener(){
            public boolean onTouch(View v,MotionEvent e){
                if(e.getAction()==MotionEvent.ACTION_DOWN){
                    down[0]=e.getX(); down[1]=e.getY(); downT[0]=System.currentTimeMillis();
                    return true;
                }
                if(e.getAction()==MotionEvent.ACTION_UP){
                    if(!isAdbConnected()){toast("未连接电视，先去连接页连调试通道");return true;}
                    float sx=tvW/(float)Math.max(1,v.getWidth());
                    float sy=tvH/(float)Math.max(1,v.getHeight());
                    int x1=(int)(down[0]*sx),y1=(int)(down[1]*sy);
                    int x2=(int)(e.getX()*sx),y2=(int)(e.getY()*sy);
                    long dt=Math.max(80,System.currentTimeMillis()-downT[0]);
                    if(Math.abs(x2-x1)<24&&Math.abs(y2-y1)<24)
                        shellAsync("input tap "+x2+" "+y2,"点击 "+x2+","+y2);
                    else
                        shellAsync("input swipe "+x1+" "+y1+" "+x2+" "+y2+" "+dt,"滑动");
                    return true;
                }
                return true;
            }});
        touchBox.addView(pad,margins(new LinearLayout.LayoutParams(-1,dp(340)),14,0));
        LinearLayout tRow=new LinearLayout(this); tRow.setOrientation(LinearLayout.HORIZONTAL);
        String[][] tb={{"返回","4"},{"主页","3"},{"菜单","82"}};
        for(int i=0;i<tb.length;i++){
            Button b=remoteKey(tb[i][0],Integer.parseInt(tb[i][1]));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(54),1);
            if(i>0)lp.setMargins(dp(10),0,0,0);
            tRow.addView(b,lp);
        }
        touchBox.addView(tRow,margins(new LinearLayout.LayoutParams(-1,-2),12,0));
        body.addView(touchBox);
        c.addView(body,margins(new LinearLayout.LayoutParams(-1,-2),14,0));
        ScrollView sv=new ScrollView(this); sv.setBackground(bg); sv.addView(c); showSub(sv);
        fetchScreenshot(iv,hint,null);
    }

    // ---- 设备截图 page ----
    private void screenshotPage(){
        final LinearLayout c=subCol("设备截图","SCREENSHOT · 电视画面",null,null);
        LinearLayout card=whiteCard();
        FrameLayout frame=new FrameLayout(this);
        frame.setBackground(rounded(0xFF14161A,22));
        final ImageView iv=new ImageView(this); iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        frame.addView(iv,new FrameLayout.LayoutParams(-1,-1));
        final TextView hint=tv("点「刷新截图」截取电视当前画面",13,false);
        hint.setTextColor(0xFFA8C7FA); hint.setGravity(Gravity.CENTER);
        FrameLayout.LayoutParams hlp=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
        hlp.setMargins(dp(10),0,dp(10),dp(10)); frame.addView(hint,hlp);
        card.addView(frame,new LinearLayout.LayoutParams(-1,dp(300)));
        final byte[][] holder=new byte[1][];
        Button refresh=bigBtn("刷新截图",true,new View.OnClickListener(){
            public void onClick(View v){fetchScreenshot(iv,hint,holder);}});
        card.addView(refresh,margins(new LinearLayout.LayoutParams(-1,dp(54)),16,0));
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        Button save=bigBtn("保存到相册",false,new View.OnClickListener(){
            public void onClick(View v){
                if(holder[0]==null){toast("先刷新截图");return;}
                toast(saveScreenshot(holder[0])?"已保存到相册 Pictures/盒子管家":"保存失败，看连接页终端");
            }});
        LinearLayout.LayoutParams slp=new LinearLayout.LayoutParams(0,dp(52),1);
        slp.setMargins(0,0,dp(10),0); row.addView(save,slp);
        row.addView(bigBtn("分享",false,new View.OnClickListener(){
            public void onClick(View v){
                if(holder[0]==null){toast("先刷新截图");return;}
                try{
                    File dir=new File(getCacheDir(),"scripts"); dir.mkdirs();
                    File f=new File(dir,"nettool_shot.png");
                    FileOutputStream o=new FileOutputStream(f); o.write(holder[0]); o.close();
                    Uri uri=Uri.parse("content://"+ScriptProvider.AUTHORITY+"/nettool_shot.png");
                    Intent i=new Intent(Intent.ACTION_SEND); i.setType("image/png");
                    i.putExtra(Intent.EXTRA_STREAM,uri);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i,"分享截图"));
                }catch(Exception e){append("[分享失败] "+e+"\n");}
            }}),new LinearLayout.LayoutParams(0,dp(52),1));
        card.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),12,0));
        c.addView(card);
        c.addView(infoCard("截图经 调试截图 抓取，排查问题时截一张发出去最方便。部分盒子播放 DRM/加密视频时画面可能为黑屏，属正常现象。",CARD,MUTED),
            margins(new LinearLayout.LayoutParams(-1,-2),14,0));
        showSubScroll(c);
        fetchScreenshot(iv,hint,holder);
    }

    // ---- 开启 ADB 教程 page ----
    // {品牌, 副标题, 正文} 正文以空行分段，每段一种方法。来源：公开教程汇总（2026-12 联网核对），
    // 标「未验证/网友反馈」的机型差异大，以电视实际菜单为准。
    private static final String[][] ADB_BRANDS={
        {"先试通用法","安卓电视/盒子通用",
         "方法一 · 连点版本号（先试这个）\n设置 → 关于本机/关于电视 → 光标停在「版本号 / 产品型号 / 内部版本号」上，连按确认键 7 次（5–10 次），提示已进入开发者模式 → 返回设置 → 开发者选项 → 打开「USB 调试 / ADB 调试」，有「网络调试」的一并打开。\n\n方法二 · 只有无线调试（安卓 11+ 新机型）\n开发者选项里只有「无线调试」没有 USB/网络调试时：打开无线调试 → 使用配对码配对设备，记下屏幕上的 IP:端口和 6 位配对码。盒子管家 目前走 5555 直连，这类电视需先在电脑配对后执行 adb tcpip 5555，或改用 U 盘装应用。\n\n打开后怎么连\n电视和手机连同一局域网（访客 Wi-Fi 会隔离，别用）→ 设置 → 网络记下电视 IP → 回 盒子管家 连接页填 IP、端口 5555。第一次连接电视弹「允许 USB 调试」，勾始终允许再点允许。"},
        {"TCL / 雷鸟","TCL · 雷鸟 · FFalcon",
         "方法一 · 本机信息按键（最常用）\n设置 → 关于 → 本机信息，在此页用遥控器依次按「上、下、左、右」（间隔别超 1 秒），底部出现「更多」→ 打开 ADB 开关。\n\n方法二 · 通用法\n设置 → 系统 → 关于本机，连点版本号 7 次 → 开发者选项 → 打开 USB/ADB 调试、网络 ADB。\n\n方法三 · 老机型工厂菜单（有数字键，未验证）\n信源 → 模拟接收 → 菜单 → 显示 → 专业设定 → 光标移到「对比度」→ 快输 1950 进工厂菜单 → Other → ADB 打开。MT25/MT36/MS801/MS901 等老系列：音量减到 0 → 菜单光标移至对比度 → 2 秒内按 9735。\n\n注意\n部分 TCL 固件装应用有签名白名单，ADB 连得上但装 APK 失败，改走当贝市场/多屏互动推送。工厂菜单只改 ADB 一项。"},
        {"海信 / VIDDA","海信 · VIDDA · VIDAA",
         "方法一 · VIDAA 助手授权（先试）\n我的应用 → VIDAA 助手 → 设置 → 电视调试授权，打开后回连接页连 5555。\n\n方法二 · 通用法\n设置 → 关于 → 版本号连按确认键 7–8 次 → 开发者选项 → 打开 USB 调试。找不到开发者选项就用方法三。\n\n方法三 · 雪花/工厂模式（VIDDA 常用）\n设置 → 声音（先关杜比全景声/AI 音质，不然声音平衡是灰的）→ 高级/专业音响设置 → 声音平衡，在滑块页交替快按「菜单、确认」两三轮，出现雪花和大写 M → 按菜单进工厂菜单 → 选项 → To Fac 由 U 改 M → 重启。重启后设置 → 关于 → 本机信息连按菜单键 3–5 次打开原生设置 → 关于手机 → 版本号连按 7 次 → 开发者选项 → 打开 USB 调试（有无线调试一并开）。\n\n方法四 · 工厂代码（老机型，未验证）\n声音平衡页输 0532（部分机型 1969）进工厂模式；XT770：声音平衡页按上上下下左右再按菜单；K560/K580：声音平衡选定后输 1969 再按菜单。\n\n注意\nTo Fac 只改一次、只改这一项，反复改有网友反馈 USB 失灵需恢复出厂。海外纯 VIDAA 系统不是安卓，不开放 ADB，只能 U 盘/商店装。"},
        {"创维 / 酷开","创维 · 酷开 · 酷开系统",
         "方法一 · 本机信息按键（最常用）\n设置 → 关于本机 → 本机信息，在此页缓慢依次按「上、上、下、下、左、右、左、右」进工厂菜单（部分机型密码 123456）→ 通用设置/常用开关/高级设置 → ADB 开关打开 → 断电重启（拔插头，不是待机）。\n\n方法二 · 通用法\n设置 → 关于电视 → 软件版本号连点 7 次 → 开发者选项 → 打开 USB 调试。\n\n方法三 · 快速演示模式（酷开 6.x 藏开关时，网友实测）\n设置 → 关于本机 → 本机信息 → 更多信息：白色界面按「上上下下左左右右」，灰色界面按「上上下下左右左右」→ 打开快速演示模式 → 回主页我的应用搜 YYTS 装「应用调试」（密码有网友反馈 69573028，未验证）→ 里面开 ADB。演示模式亮度拉满，用完关掉。\n\n方法四 · 老机型工厂按键（未验证，按机芯）\n8H11/8H06：按住菜单再按 978；8DA5 等：音量减到 0 后输 0755；8DA8/8DA6：音量到 0 后输 0707；多款 8M/8K 机芯：音量减到 0 同时按屏显键。进工厂后找 ADB/Adbd Enable 打开。\n\n创维机顶盒\n运营商盒子看「运营商盒子」一栏；不少创维盒子 Telnet 3000 可先登录开 adbd。"},
        {"长虹","长虹智能电视",
         "方法一 · 通用法（先试）\n设置 → 关于电视 → 版本号/构建号连点 7 次 → 开发者选项 → 打开 USB/ADB 调试。\n\n方法二 · 工厂模式 0816（有数字键）\n切到 TV 模式 → 菜单 → 设置 → 情景模式 → 标准模式 → 依次按 0、8、1、6 进工厂模式 → 找 ADB/调试开关打开。\n\n方法三 · 无数字键遥控器\n同方法二到标准模式后，按「上、右、右」调出屏幕键盘，再选 0、8、1、6。\n\n注意\n工厂菜单只改 ADB 一项；部分新机型工厂入口已取消，只能用方法一。"},
        {"康佳","康佳 · KKTV",
         "方法一 · 菜单 + 2008（最常用）\n切到 TV/模拟电视界面 → 按菜单键 → 输入 2008，稍等出现 Factory Menu 工厂菜单 → 其他选项 → 打开 ADB/远程调试。\n\n方法二 · 回看键五连\n按菜单键弹出普通设置菜单后，连续按 5 次「回看」键进工厂模式 → 开 ADB。\n\n方法三 · 通用法\n设置 → 关于本机 → 版本号连点 7 次 → 开发者选项 → 打开 ADB 调试。\n\n老机型（未验证）\n42K1/55K1 等系列：工厂菜单高级设置里开 ADB，密码 123456；40K1Y/49K1Y/49K1C：其它设置里 Adbd Enable 改为 1；40U1/58U1 工厂菜单无 ADB 项，有说法升级固件后自动打开。"},
        {"海尔 / 模卡","海尔 · 模卡 MOOKA · 统帅",
         "方法一 · 信源键组合（最常用）\n按电视机身上的信号源键弹出信源菜单 → 遥控器依次按「左、左、上、右」进工厂菜单 → 菜单键翻到第二页 → Other Option → adb debug 设为开。部分机型组合是「左、左、右、右」（网友反馈，两个都试）。\n\n方法二 · 通用法（新机型）\n设置 → 关于本机 → 版本号连点 7 次 → 开发者选项 → 打开 ADB/USB 调试。\n\n注意\n工厂菜单只改 adb debug 一项，尤其不要选工厂复位。"},
        {"小米 / 红米","小米电视 · Redmi · 小米盒子",
         "方法一 · 账号与安全（最常用）\n设置 → 账号与安全 → 打开「ADB 调试」和「安装未知来源的应用」。找不到先做方法二激活开发者模式。\n\n方法二 · 连点产品型号\n设置 → 关于 → 光标停在「产品型号/产品类型」连按确认键，直到提示进入开发者模式 → 回账号与安全开 ADB 调试。小米盒子：设置 → 系统设置 → 账号与安全，或关于里连点产品型号 7 次。\n\n方法三 · 新系统\n设置 → 我的设备/关于 → 连点版本号 7 次 → 开发者选项 → 打开 USB/网络调试。\n\n注意\n小米多数机型只开 USB ADB、网络 5555 不通：用 USB 双公头线连电视黑色 USB 口（蓝色 3.0 口不行）有线连一次，执行 adb tcpip 5555 后才能无线连，重启失效。连接时电视弹授权要选始终允许。"},
        {"华为智慧屏","华为 Vision · 智慧屏",
         "方法一 · 连点版本号（最常用）\n设置 → 通用/系统 → 关于本机 → 版本号连按确认键 7 次 → 返回系统和更新/通用 → 开发人员选项 → 同时打开「USB 调试」和「ADB 调试/启用 ADB」→ 重启一次生效。\n\n方法二 · 型号按键组合（网友反馈，未验证）\n设置 → 系统 → 关于本机 → 光标停在「型号」，按「左、左、右、右」重复 3 次提示进入开发人员模式 → 通用 → 其他 → 开发人员选项打开调试。\n\n注意\n装应用时电视会弹两次安装确认，都要点继续安装。纯鸿蒙新机型可能不开放 ADB，连不上改 U 盘装。"},
        {"荣耀智慧屏","荣耀 · Honor",
         "先说结论\n多份公开教程称荣耀智慧屏不开放 ADB 调试，连点版本号也调不出开关，不用反复试（来源不一，未验证到具体型号）。\n\n可以试一次\n设置 → 关于本机 → 版本号连点 7 次，若出现开发者选项就打开 USB/ADB 调试并重启；没有就停手。\n\n替代办法\nU 盘装 APK：把安装包拷 U 盘插电视，在文件管理/媒体中心里点开安装，提示未知来源时允许。"},
        {"天猫魔盒","天猫魔盒全系列",
         "方法一 · 通用法\n设置 → 关于 → 版本号连点 7 次 → 开发者选项 → 打开 USB/网络调试。\n\n方法二 · 通用设置里开\n我的 → 设置 → 通用设置 → 开发者模式/远程调试模式 → 开启。部分型号出厂就开放 ADB，直接回连接页连 IP:5555 试。\n\n注意\n装应用前在设置里打开「允许安装未知应用」。阿里 YunOS 老盒子可能不开放 ADB，只能 U 盘装。"},
        {"乐视","乐视超级电视",
         "方法一 · 信号源 + 2580（最常用）\n按信号源键 → 输入 2580 进工程界面 → 其他选项 → 拉到底 → ADB 调试打开 → 重启电视。\n\n方法二 · 信号源 + 147（网友反馈，未验证）\n按信号源键 → 输入 147 进工程/调试界面找 ADB 开关。\n\n方法三 · 通用法\n设置 → 关于 → 版本号连点 7 次 → 开发者选项 → 打开 ADB 调试。\n\n注意\n老款乐视有教程称不开放 ADB，试不出来改 U 盘在文件管理里装。"},
        {"索尼","Sony BRAVIA · 安卓/Google TV",
         "方法一 · 连点内部版本号（最常用）\n设置 → 设备偏好设置 → 关于 → 光标停在「内部版本号/Build」连按确认键 7 次（别点安卓版本）→ 返回出现开发者选项 → 打开「USB 调试/ADB 调试/网络调试」。老系统再到安全和限制打开未知来源。\n\n方法二 · Google TV 新机型\n设置 → 系统 → 关于 → 「Android TV OS 版本」连点 7 次 → 开发者选项开调试。安卓 11+ 只有无线调试的：开无线调试 → 配对码配对，需先电脑配对再 adb tcpip 5555，盒子管家 才能直连。\n\n方法三 · 工程模式（老机型，未验证，一般不用）\n待机状态依次按屏显、5、音量+、电源进工程模式，只看不改参数。"},
        {"三星","Samsung · Tizen 系统",
         "先说结论\n三星电视是 Tizen 系统，不是安卓，没有 ADB，盒子管家 连不上，也装不了安卓 APK。工程模式（待机按显示、项目、静音、电源）是维修菜单，不要进去改参数。\n\n能做的\n装应用走三星应用商店；关广告在设置 → 常规 → 隐私/广告相关选项里找（型号不同位置不同）。想用安卓应用需外接安卓盒子。"},
        {"LG","LG · webOS 系统",
         "先说结论\nLG 电视是 webOS 系统，不是安卓，没有 ADB，盒子管家 连不上，也装不了安卓 APK。开发者模式是给 webOS 应用开发用的，和安卓 ADB 不是一回事。\n\n能做的\n装应用走 LG Content Store；想用安卓应用需外接安卓盒子。"},
        {"飞利浦","Philips · TP Vision",
         "方法一 · 原生安卓/Google TV 机型（先试）\n设置 → 设备偏好设置/系统 → 关于 → 内部版本号连点 7 次 → 开发者选项 → 打开 USB/网络调试。\n\n方法二 · 国行老机型工厂模式（网友汇总，未验证）\n设置 → 关于本机 → 本机信息 → 本机展示，在此页依次按「上、上、下、下、左、右、左、右」进工厂模式 → 通用设置/高级设置 → ADB 开关打开。部分机型高级设置密码 123456；40K1Y 等机型找 Adbd Enable 改为 1。\n\n注意\n飞利浦 SAPHI/Titan 系统机型不是安卓，不开放 ADB。先确认设置里有没有安卓版本号再试。"},
        {"微鲸","微鲸电视",
         "方法一 · 安全设置里直接开\n设置 → 安全 → ADB 调试打开（微鲸遥控器无数字键，开关就放在这里）。\n\n方法二 · 通用法\n设置 → 关于本机 → 版本号连点 7 次 → 开发者选项 → 打开 ADB 调试。\n\n注意\n微鲸已停产多年，固件版本差异大，两个方法都找不到就 U 盘装。"},
        {"夏普","夏普 · AQUOS",
         "方法一 · 原生安卓/Google TV 机型（先试）\n设置 → 设备偏好设置 → 关于 → 内部版本号连点 7 次 → 开发者选项 → 打开 USB/网络调试。\n\n方法二 · 国行老机型工厂菜单（网友汇总，未验证）\n设置 → 系统设置 → 本机信息，在此页依次按「上、上、下、下、左、右、左、右」进工厂菜单 → 通用设置 → ADB 开关打开。\n\n注意\n2012–2015 年安卓 4.x 老机型即使连上也改不了多少，别折腾；工厂菜单只改 ADB 一项。"},
        {"东芝","东芝 · 海信代工机型多",
         "方法一 · 系统信息按键（网友汇总，未验证）\n设置 → 系统信息，进去后遥控器依次按「上、下、左、右」，出现 ADB 开关后打开。\n\n方法二 · 原生安卓机型\n设置 → 设备偏好 → 关于 → Build/内部版本号连点 7 次 → 开发者选项 → 打开 USB 调试。\n\n方法三 · 海信代工机型\n菜单和海信一模一样的，按「海信 / VIDDA」一栏的方法试（VIDAA 助手授权、雪花模式）。"},
        {"松下","Panasonic · 多种系统",
         "先分清系统\n松下有 My Home Screen（非安卓）、安卓 TV、Google TV 三种。设置 → 关于里能看到安卓/Google TV 版本的才有 ADB；My Home Screen 机型不开放 ADB，只能用自带商店。\n\n安卓/Google TV 机型\n设置 → 设备偏好设置/系统 → 关于 → 内部版本号连点 7 次 → 开发者选项 → 打开 USB/网络调试（同索尼方法）。\n\n注意\n松下国行机型资料少，以上为通用法推断，未验证到具体型号。"},
        {"运营商盒子","魔百盒 · 中兴 · 烽火 · 创维 · 华为",
         "先直连试\n不少运营商盒子出厂就开 ADB，直接回连接页填盒子 IP、5555 连。连不上再按下面找开关。省份/批次不同方法差异极大，以下为公开汇总，未验证。\n\n创维盒子（E900 系列）\n设置 → 更多/其他/高级设置，在此页连续按右键多次（或长按右键）调出 USB 调试开关打开；部分型号十次菜单键 + 一次右键/音量加。创维盒子还常开 Telnet 3000，先 Telnet 登录开 adbd 再连 ADB。\n\n中兴盒子（B860 系列）\n长按返回键 3–10 秒松开再按左键，弹出打开 ADB 界面。部分省份要把屏幕二维码/MAC 发厂家换验证码才能开，这种没法自己绕；少数型号设置里直接有打开 ADB 按钮。\n\n烽火盒子（HG680 系列）\n多数直连；或版本信息连点确定进开发者模式 → 高级设置开 ADB 服务；个别型号隐藏菜单代码如 #600498#（未验证）。\n\n华为盒子（Q21 等）\n需厂家 STB 工具在「允许远程连接」里取密码开远程连接，个人一般拿不到，优先试直连和 Telnet 探测。\n\n魔百盒/朝歌/易视腾等\n部分需厂家工具生成机器码换 license 才能开 ADB；M301H 有网友反馈按绿黄绿黄进后台、ADB 端口 30016。拿不到厂家授权就别硬试，改 U 盘装或换盒子。\n\nTelnet 兜底\n连接页用探测扫 23/3000/2323 端口，能 Telnet 登录的盒子执行开 adbd 命令后再连 5555。"},
        {"其他品牌","当贝 · 极米 · 投影 · 通用盒子",
         "当贝盒子/投影\n设置 → 关于 → 版本号连点 7 次 → 开发者选项 → 打开 USB/网络调试。当贝对第三方应用最友好，也可直接 U 盘装。\n\n极米投影\n设置里通常没有开发者选项，连点版本号无效（网友反馈），改 U 盘安装。坚果等投影先试通用法。\n\n腾讯极光/华为荣耀盒子\n设置 → 关于本机 → 版本号连点 7 次 → 开发者选项 → 打开 ADB/USB 调试。\n\nPPTV（未验证）\n设置 → 联系我们 → 按「上、右、下、左」出隐藏界面，下拉找 ADB 打开。\n\n都找不到时\n先确认是不是安卓系统（三星 Tizen、LG webOS、Roku、海信海外 VIDAA、飞利浦 SAPHI 都不是安卓，没有 ADB）。是安卓但入口被锁的，改 U 盘在文件管理里装应用，别反复试工厂代码。"}};
    private int adbMethodCount(int idx){
        int mc=0,alt=0;
        for(String sec:ADB_BRANDS[idx][2].split("\n\n")){
            String t=sec.split("\n")[0];
            if(t.startsWith("方法"))mc++;
            else if(!t.equals("注意")&&!t.equals("先说结论")&&!t.equals("能做的")
                &&!t.equals("先分清系统")&&!t.equals("先直连试")&&!t.equals("都找不到时")
                &&!t.equals("打开后怎么连"))alt++;
        }
        return mc==0?alt:mc;
    }
    // 二级页：只列品牌（括号里是方法数），点品牌进三级详情页
    private void adbGuidePage(){
        LinearLayout c=subCol("开启调试通道","各品牌开启方法",null,null);
        c.addView(infoCard("调试通道就是电视菜单里写的 ADB（电视上就这么显示，下面教程保留原名方便对照）。先选你的电视品牌，进去按方法逐个试；方法不对就返回这一页换品牌/换方法。打开后回连接页填电视 IP、端口 5555 连接，第一次连接电视上会弹授权确认，点「允许」并勾选始终允许。工厂菜单是维修入口，只改这一项，别动其他参数。标「未验证」的方法来自网友汇总，机型差异大，以电视实际菜单为准。",0xFFE3EEFF,0xFF3A3F47));
        LinearLayout grid=new LinearLayout(this); grid.setOrientation(LinearLayout.VERTICAL);
        for(int r=0;r<ADB_BRANDS.length;r+=2){
            LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
            for(int i=r;i<Math.min(r+2,ADB_BRANDS.length);i++){
                final int idx=i;
                Button b=btn(ADB_BRANDS[i][0]+"（"+adbMethodCount(i)+"）",new View.OnClickListener(){
                    public void onClick(View v){adbBrandPage(idx);}});
                b.setSingleLine(true);
                b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,15);
                b.setBackground(rounded(CARD,20)); b.setTextColor(TEXT); b.setElevation(dp(1));
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(56),1);
                if(i>r)lp.setMargins(dp(10),0,0,0);
                row.addView(b,lp);
            }
            grid.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),r==0?16:10,0));
        }
        c.addView(grid);
        c.addView(infoCard("连不上先检查：电视和手机在同一局域网、电视 IP 没变、调试通道 开关还开着（部分机型重启/待机后自动关，要重开）。用完建议关掉 调试通道。",CARD,MUTED),
            margins(new LinearLayout.LayoutParams(-1,-2),14,0));
        showSubScroll(c);
    }
    // 三级页：某品牌全部方法分段列举；左上返回/系统返回键都回品牌列表
    private void adbBrandPage(final int idx){
        LinearLayout c=subCol(ADB_BRANDS[idx][0]+" 开启调试通道",ADB_BRANDS[idx][1],null,null);
        String[] secs=ADB_BRANDS[idx][2].split("\n\n");
        for(int i=0;i<secs.length;i++){
            LinearLayout card=whiteCard();
            int nl=secs[i].indexOf('\n');
            if(nl>0){
                card.addView(tv(secs[i].substring(0,nl),15,true));
                TextView body=tv(secs[i].substring(nl+1),14,false);
                body.setTextColor(MUTED); body.setLineSpacing(dp(4),1f);
                card.addView(body,margins(new LinearLayout.LayoutParams(-1,-2),8,0));
            }else{
                TextView body=tv(secs[i],14,false);
                body.setTextColor(MUTED); body.setLineSpacing(dp(4),1f);
                card.addView(body);
            }
            c.addView(card,margins(new LinearLayout.LayoutParams(-1,-2),i==0?0:10,0));
        }
        Button goConn=bigBtn("打开好了，去连接",true,go(1));
        c.addView(goConn,margins(new LinearLayout.LayoutParams(-1,dp(52)),14,0));
        showSubScrollNested(c);
    }
    @Override protected void onDestroy(){
        handler.removeCallbacks(adbKeepalive); guardOn=false; handler.removeCallbacks(guardTick);
        adbWanted=false; releaseAdbLocks();
        if(telnet!=null)telnet.close(); if(adb!=null)adb.close(); super.onDestroy();
    }
}
