package cn.littlefox.reader;

import android.app.*;
import android.os.*;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.speech.tts.*;
import android.view.*;
import android.widget.*;
import java.util.*;

public class MainActivity extends Activity {
    private final int GREEN=Color.rgb(18,155,118), DARK=Color.rgb(34,60,59), BG=Color.rgb(246,247,239);
    private TextToSpeech tts; private boolean ttsReady=false, showChinese=true, repeating=false, playing=false;
    private final LinkedHashSet<String> vocabulary=new LinkedHashSet<>();
    private android.content.SharedPreferences prefs;
    private int lessonIndex=0, sentenceIndex=-1; private float speechRate=1f;
    private LinearLayout lines; private TextView counter, unit, topic, bookName; private Button play, repeat, translate;
    private final String[][] lessons={{"Hello!","打招呼","Hello! I’m Finn.","你好！我是芬恩。","Hi! I’m Lily.","嗨！我是莉莉。","Nice to meet you!","很高兴认识你。","Nice to meet you, too!","我也很高兴认识你。"},{"Good morning!","早上好","Good morning, Lily!","早上好，莉莉！","Good morning, Finn!","早上好，芬恩！","How are you today?","你今天好吗？","I’m fine, thank you!","我很好，谢谢你！"},{"My schoolbag","我的书包","What’s in your schoolbag?","你的书包里有什么？","Two books and a pencil.","两本书和一支铅笔。","Can I see your pencil?","我能看看你的铅笔吗？","Sure. Here you are!","当然。给你！"},{"Colours","颜色","Look at the flowers!","看那些花！","I like the yellow ones.","我喜欢黄色的花。","What colour is the sky?","天空是什么颜色的？","It’s blue!","是蓝色的！"},{"Let’s count!","数一数","Can you count to five?","你会数到五吗？","One, two, three, four, five!","一、二、三、四、五！","How many ears do you have?","你有几只耳朵？","I have two ears!","我有两只耳朵！"},{"See you!","再见","It’s time to go home.","该回家了。","Goodbye, Finn!","再见，芬恩！","See you tomorrow!","明天见！","See you!","回头见！"}};
    private AppUpdater updater;

    @Override public void onCreate(Bundle b){super.onCreate(b); getWindow().setStatusBarColor(Color.WHITE); if(Build.VERSION.SDK_INT>=26)getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR); prefs=getSharedPreferences("reader",0); vocabulary.addAll(prefs.getStringSet("vocabulary",new LinkedHashSet<>())); build(); initTts(); updater = new AppUpdater(this, b); updater.check(false);}
    private TextView tv(String text,float size,int color){TextView t=new TextView(this);t.setText(text);t.setTextSize(size);t.setTextColor(color);t.setGravity(Gravity.CENTER_VERTICAL);return t;}
    private GradientDrawable bg(int color,float radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(radius);return d;}
    private Button btn(String text){Button b=new Button(this);b.setText(text);b.setTextColor(DARK);b.setTextSize(12);b.setAllCaps(false);b.setMinWidth(0);b.setPadding(8,4,8,4);b.setBackground(bg(Color.WHITE,28));return b;}
    private void build(){
      LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(BG);
      LinearLayout nav=new LinearLayout(this);nav.setGravity(Gravity.CENTER_VERTICAL);nav.setPadding(20,10,16,10);nav.setBackgroundColor(Color.WHITE);
      TextView fox=tv("🦊",28,DARK);fox.setGravity(Gravity.CENTER);nav.addView(fox,new LinearLayout.LayoutParams(44,44));
      TextView title=tv("小狐英语点读",18,DARK);title.setTypeface(null,1);nav.addView(title,new LinearLayout.LayoutParams(0,56,1));
      Button saved=btn("生词本");nav.addView(saved,new LinearLayout.LayoutParams(-2,48)); saved.setOnClickListener(v->showVocabulary()); Button library=btn("切换教材");library.setTextColor(GREEN);nav.addView(library,new LinearLayout.LayoutParams(-2,48)); library.setOnClickListener(v->showLibrary());
      root.addView(nav,new LinearLayout.LayoutParams(-1,68));
      LinearLayout heading=new LinearLayout(this);heading.setGravity(Gravity.CENTER_VERTICAL);heading.setPadding(20,16,20,8);
      bookName=tv("三年级上册 · 原创示例",16,DARK);bookName.setTypeface(null,1);heading.addView(bookName,new LinearLayout.LayoutParams(0,52,1));
      Button prev=btn("‹"), next=btn("›");prev.setTextSize(28);next.setTextSize(28);heading.addView(prev,new LinearLayout.LayoutParams(48,48));counter=tv("",14,DARK);counter.setGravity(Gravity.CENTER);heading.addView(counter,new LinearLayout.LayoutParams(55,48));heading.addView(next,new LinearLayout.LayoutParams(48,48));root.addView(heading);
      ScrollView scroll=new ScrollView(this); LinearLayout content=new LinearLayout(this);content.setOrientation(LinearLayout.VERTICAL);content.setPadding(18,4,18,26);
      LinearLayout card=new LinearLayout(this);card.setOrientation(LinearLayout.VERTICAL);card.setPadding(18,18,18,14);card.setBackground(bg(Color.WHITE,28));
      LinearLayout top=new LinearLayout(this);top.setGravity(Gravity.CENTER_VERTICAL);unit=tv("第 1 课",15,Color.rgb(112,70,17));unit.setGravity(Gravity.CENTER);unit.setBackground(bg(Color.rgb(255,223,128),16));top.addView(unit,new LinearLayout.LayoutParams(70,42));topic=tv("",24,DARK);topic.setTypeface(null,1);topic.setPadding(12,0,0,0);topic.setIncludeFontPadding(true);topic.setMaxLines(2);top.addView(topic,new LinearLayout.LayoutParams(0,56,1));translate=btn("中文  ●");translate.setTextColor(GREEN);top.addView(translate,new LinearLayout.LayoutParams(-2,44));translate.setOnClickListener(v->{showChinese=!showChinese;translate.setText(showChinese?"中文  ●":"中文  ○");render();});card.addView(top);
      LinearLayout illustration=new LinearLayout(this);illustration.setGravity(Gravity.CENTER);illustration.setPadding(0,14,0,14);TextView art=tv("🦊  Finn & Lily\n\n      👋  Hello!",23,Color.rgb(55,98,86));art.setGravity(Gravity.CENTER);art.setBackground(bg(Color.rgb(231,250,241),24));illustration.addView(art,new LinearLayout.LayoutParams(-1,150));card.addView(illustration);
      lines=new LinearLayout(this);lines.setOrientation(LinearLayout.VERTICAL);card.addView(lines);
      LinearLayout foot=new LinearLayout(this);foot.setGravity(Gravity.CENTER_VERTICAL);foot.setPadding(0,16,0,0);Button rate=btn("1.0× 语速");rate.setOnClickListener(v->{speechRate=speechRate>=1.5f?0.75f:speechRate+0.25f;rate.setText(String.format(Locale.US,"%.2f× 语速",speechRate));});foot.addView(rate,new LinearLayout.LayoutParams(0,52,1));play=btn("▶  播放本课");play.setTextColor(Color.WHITE);play.setTextSize(16);play.setBackground(bg(GREEN,30));play.setOnClickListener(v->playLesson());foot.addView(play,new LinearLayout.LayoutParams(0,56,1.3f));repeat=btn("↻  单句循环");repeat.setOnClickListener(v->{repeating=!repeating;repeat.setText(repeating?"↻  已开启":"↻  单句循环");});foot.addView(repeat,new LinearLayout.LayoutParams(0,52,1));card.addView(foot);content.addView(card);scroll.addView(content);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));setContentView(root);
      root.setOnApplyWindowInsetsListener((v,insets)->{if(Build.VERSION.SDK_INT>=30){android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars());v.setPadding(bars.left,bars.top,bars.right,bars.bottom);}else{v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());}return insets;});root.requestApplyInsets();prev.setOnClickListener(v->{if(lessonIndex>0){lessonIndex--;render();}});next.setOnClickListener(v->{if(lessonIndex<lessons.length-1){lessonIndex++;render();}});render();
    }
    private void render(){String[] l=lessons[lessonIndex];topic.setText(l[0]);unit.setText("第 "+(lessonIndex+1)+" 课");counter.setText((lessonIndex+1)+" / "+lessons.length);lines.removeAllViews();sentenceIndex=-1;for(int i=0;i<4;i++){final int idx=i;LinearLayout row=new LinearLayout(this);row.setOrientation(LinearLayout.VERTICAL);row.setPadding(14,8,10,8);row.setBackground(bg(Color.rgb(248,251,248),18));LinearLayout englishLine=new LinearLayout(this);englishLine.setGravity(Gravity.CENTER_VERTICAL);TextView tx=tv(l[2+i*2],18,DARK);tx.setTypeface(null,1);tx.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);tx.setSingleLine(false);tx.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_HIGH_QUALITY);englishLine.addView(tx,new LinearLayout.LayoutParams(0,-2,1));Button speak=btn("🔊");speak.setOnClickListener(v->speak(idx));englishLine.addView(speak,new LinearLayout.LayoutParams(44,42));row.addView(englishLine,new LinearLayout.LayoutParams(-1,-2));if(showChinese){TextView cn=tv(l[3+i*2],14,Color.rgb(104,123,121));cn.setPadding(0,2,48,0);row.addView(cn,new LinearLayout.LayoutParams(-1,-2));}row.setOnLongClickListener(v->{addVocabulary(l[2+idx*2]);return true;});LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2);rp.setMargins(0,0,0,8);lines.addView(row,rp);}}
    private void initTts(){tts=new TextToSpeech(this,s->{if(s==TextToSpeech.SUCCESS){int r=tts.setLanguage(Locale.US);ttsReady=r!=TextToSpeech.LANG_MISSING_DATA&&r!=TextToSpeech.LANG_NOT_SUPPORTED;tts.setOnUtteranceProgressListener(new UtteranceProgressListener(){public void onStart(String id){}public void onDone(String id){runOnUiThread(()->{if("vocab".equals(id))return;int done;try{done=Integer.parseInt(id);}catch(NumberFormatException e){return;}if(repeating)speak(done);else if(playing&&done<3)speak(done+1);else{playing=false;play.setText("▶  播放本课");}});}public void onError(String id){}});}});}
    private void speak(int i){if(!ttsReady)return;sentenceIndex=i;String text=lessons[lessonIndex][2+i*2];tts.setSpeechRate(speechRate);tts.speak(text,TextToSpeech.QUEUE_FLUSH,null,Integer.toString(i));}
    private void playLesson(){if(playing){tts.stop();playing=false;play.setText("▶  播放本课");}else{playing=true;play.setText("■  停止播放");speak(0);}}
    private void addVocabulary(String word){vocabulary.add(word);prefs.edit().putStringSet("vocabulary",new LinkedHashSet<>(vocabulary)).apply();Toast.makeText(this,"已加入生词本："+word,Toast.LENGTH_SHORT).show();}
    private void showVocabulary(){LinearLayout box=new LinearLayout(this);box.setOrientation(LinearLayout.VERTICAL);box.setPadding(26,4,26,4);if(vocabulary.isEmpty())box.addView(tv("长按课文句子即可加入生词本",16,DARK));for(String word:new ArrayList<>(vocabulary)){LinearLayout r=new LinearLayout(this);r.setGravity(Gravity.CENTER_VERTICAL);TextView t=tv(word,18,DARK);r.addView(t,new LinearLayout.LayoutParams(0,50,1));Button s=btn("🔊");s.setOnClickListener(v->{if(ttsReady){tts.setSpeechRate(0.85f);tts.speak(word,TextToSpeech.QUEUE_FLUSH,null,"vocab");}});r.addView(s,new LinearLayout.LayoutParams(56,46));box.addView(r);}new AlertDialog.Builder(this).setTitle("生词本（"+vocabulary.size()+"）").setView(box).setNegativeButton("关闭",null).setPositiveButton("清空",(d,w)->{vocabulary.clear();prefs.edit().remove("vocabulary").apply();}).show();}
    private void showLibrary(){new AlertDialog.Builder(this).setTitle("教材与更新").setItems(new String[]{"导入照片或 PDF · 英文点读", "打开官方教材平台", "检查软件更新"},(d,w)->{if(w==0){if(tts!=null)tts.stop();playing=false;repeating=false;play.setText("▶  播放本课");repeat.setText("↻  单句循环");startActivity(new android.content.Intent(this,TextbookActivity.class));}else if(w==1){try{startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,android.net.Uri.parse("https://basic.smartedu.cn/")));}catch(android.content.ActivityNotFoundException e){Toast.makeText(this,"没有可用的浏览器",Toast.LENGTH_SHORT).show();}}else openUpdates();}).setNegativeButton("关闭",null).show();}
    private void openUpdates() { updater.check(true); }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused && updater != null) updater.showPendingOffer();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        updater.save(state);
    }

    @Override protected void onActivityResult(int request, int result, android.content.Intent data) {
        super.onActivityResult(request, result, data);
        if (request == AppUpdater.INSTALL_PERMISSION) updater.permissionReturned();
    }

    @Override protected void onDestroy(){if(updater!=null)updater.destroy();if(tts!=null){tts.stop();tts.shutdown();}super.onDestroy();}
}

