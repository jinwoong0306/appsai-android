package kr.example.haliltalk;

import android.app.*;
import android.app.usage.*;
import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.graphics.Color;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import java.util.*;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.character.CharacterCatalog;
import kr.example.haliltalk.character.CharacterView;
import kr.example.haliltalk.ai.ChatController;
import kr.example.haliltalk.shop.DemoShopStore;

public class MainActivity extends Activity {
    @Override protected void attachBaseContext(Context base){super.attachBaseContext(KoreanUi.activityContext(base));}
    private String openedDatabase;
    private boolean resumed;
    private long displayedMessageId;
    private long replyCheckInId;
    private long pendingUsageFriend;
    private long pendingUsageGeneration;
    private String pendingUsageAccount, pendingUsagePackage;
    SQLiteDatabase db; LinearLayout root, body; int friendId; String friendName; boolean showingHome, showingApps;
    final List<ResolveInfo> allApps=new ArrayList<>(), visibleApps=new ArrayList<>();
    final Map<String,String> appNames=new HashMap<>();
    BaseAdapter appsAdapter;
    AlertDialog personalityDialog;
    boolean showingCharacter;
    String selectedPackage="",selectedLabel="",query="",nickname="",character="chat",hat="none",face="none",prop="none";
    int personality=0,accessoryTab=0;
    ChatController chatController;
    DemoShopStore shopStore;
    final Runnable chatChanged=()->{
        if(showingHome)renderHomeFriends();
        else if(!showingApps&&!showingCharacter)refreshChat();
    };
    AlertDialog consentDialog,chatOptions;
    final String[] personalities={"다정한 친구","장난기 많은 친구","차분한 친구"};
    @Override public void onCreate(Bundle b){
        setTheme(R.style.AppTheme);super.onCreate(b);
        if(!kr.example.haliltalk.auth.AccountSession.isEntered(this)){
            requireSession();return;
        }
        openedDatabase=kr.example.haliltalk.auth.AccountSession.databaseName(this);
        if(android.os.Build.VERSION.SDK_INT>=30)getWindow().setDecorFitsSystemWindows(false);
        db=new FriendsDatabase(this).getWritableDatabase();
        shopStore=new DemoShopStore(db);
        chatController=((ChatApplication)getApplication()).chat();
        if(b!=null){
            selectedPackage=b.getString("selected_package","");selectedLabel=b.getString("selected_label","");
            query=b.getString("query","");nickname=b.getString("nickname","");
            character=b.getString("character","chat");hat=b.getString("hat","none");
            face=b.getString("face","none");prop=b.getString("prop","none");
            personality=b.getInt("personality");accessoryTab=b.getInt("accessory_tab");
            pendingUsageFriend=b.getLong("pending_usage_friend");
            pendingUsageGeneration=b.getInt("pending_usage_process")==android.os.Process.myPid()
                    ?b.getLong("pending_usage_generation"):kr.example.haliltalk.auth.AccountSession.generation();
            pendingUsageAccount=b.getString("pending_usage_account");
            pendingUsagePackage=b.getString("pending_usage_package");
        }
        String page=b==null?"home":b.getString("page","home");
        if(page.equals("character"))configureCharacter();
        else if(page.equals("apps")){
            apps();((EditText)findViewById(R.id.app_search)).setText(b.getString("query",""));
        }else if(page.equals("chat")){
            chat(b.getInt("friend_id"),b.getString("friend_name"));
            ((EditText)findViewById(R.id.message_input)).setText(b.getString("draft",""));
            if(b.getLong("reply_checkin",0)>0)selectCheckIn(b.getLong("reply_checkin"));
        }else if(b==null&&openUsageNotification(getIntent())){}
        else if(b==null&&"new_friend".equals(getIntent().getStringExtra("destination")))startNewFriend();
        else if(b==null&&"apps".equals(getIntent().getStringExtra("destination")))apps();
        else home();
        showWelcomeIfNeeded();
        if(b==null)BottomNavigation.animateTabArrival(this,getIntent());
    }
    @Override public void setContentView(int layout){
        super.setContentView(layout);
        View content=((ViewGroup)findViewById(android.R.id.content)).getChildAt(0);
        AdaptiveLayout.bind(content,findViewById(R.id.bottom_navigation));
        ReferenceActions.systemBars(this);
    }
    @Override protected void onSaveInstanceState(Bundle state){
        if(db==null){super.onSaveInstanceState(state);return;}
        state.putString("page",showingHome?"home":showingApps?"apps":showingCharacter?"character":"chat");
        if(showingCharacter)nickname=((EditText)findViewById(R.id.friend_name)).getText().toString();
        state.putString("selected_package",selectedPackage);state.putString("selected_label",selectedLabel);
        state.putString("query",query);state.putString("nickname",nickname);
        state.putString("character",character);state.putString("hat",hat);state.putString("face",face);state.putString("prop",prop);
        state.putInt("personality",personality);state.putInt("accessory_tab",accessoryTab);
        state.putLong("pending_usage_friend",pendingUsageFriend);
        state.putLong("pending_usage_generation",pendingUsageGeneration);
        state.putInt("pending_usage_process",android.os.Process.myPid());
        state.putString("pending_usage_account",pendingUsageAccount);
        state.putString("pending_usage_package",pendingUsagePackage);
        if(showingApps)state.putString("query",((EditText)findViewById(R.id.app_search)).getText().toString());
        else if(!showingHome&&!showingCharacter){
            state.putInt("friend_id",friendId);state.putString("friend_name",friendName);
            state.putString("draft",((EditText)findViewById(R.id.message_input)).getText().toString());
            state.putLong("reply_checkin",replyCheckInId);
        }
        super.onSaveInstanceState(state);
    }
    TextView text(String s,int size){ TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(getColor(R.color.muted));t.setPadding(0,dp(16),0,dp(16));return t; }
    Button button(String s,Runnable r){Button b=new Button(this);b.setText(s);b.setOnClickListener(v->r.run());return b;}
    void screen(String title){showingHome=false;setContentView(R.layout.activity_main);root=findViewById(R.id.screen_root);body=findViewById(R.id.screen_body);TextView heading=findViewById(R.id.screen_title);heading.setText(title);}
    void home(){
        showingHome=true;showingApps=false;showingCharacter=false;setContentView(R.layout.screen_home);
        findViewById(R.id.home_reference_header).setClipToOutline(true);
        findViewById(R.id.bottom_navigation).setTag("reference");
        BottomNavigation.bind(this,R.id.nav_friends,this::navigateTo);
        ((CharacterView)findViewById(R.id.home_character)).setAppearance("chat","beret","none","none");
        ((CharacterView)findViewById(R.id.home_hero_reading)).setAppearance("reading","none","none","none");
        ((CharacterView)findViewById(R.id.home_hero_video)).setAppearance("video","none","none","none");
        ((CharacterView)findViewById(R.id.home_hero_fitness)).setAppearance("fitness","none","none","none");
        findViewById(R.id.home_help).setOnClickListener(v->HelpGuide.show(this,"home"));
        boolean dark=KoreanUi.isDark(this);
        android.widget.ImageButton theme=findViewById(R.id.home_theme);
        theme.setImageResource(dark?R.drawable.ic_theme_sun:R.drawable.ic_theme_moon);
        String themeAction=getString(dark?R.string.switch_to_light:R.string.switch_to_dark);
        theme.setContentDescription(themeAction);
        theme.setTooltipText(themeAction);
        theme.setOnClickListener(v->{KoreanUi.setDark(this,!dark);recreate();});
        findViewById(R.id.home_guide_start).setOnClickListener(v->HelpGuide.show(this,"home"));
        findViewById(R.id.home_guide_skip).setOnClickListener(v->{
            HelpGuide.skipHome(this);showWelcomeIfNeeded();
        });
        Button addFriend=findViewById(R.id.home_new_friend);
        ReferenceActions.label(addFriend,R.string.home_new_friend,R.drawable.ic_reference_add);
        addFriend.setOnClickListener(v->startNewFriend());
        View reward=findViewById(R.id.home_usage_reward);
        updateUsageRewardLink();
        reward.setOnClickListener(v->startActivity(new Intent(this,UsageThresholdActivity.class)
                .putExtra(UsageThresholdActivity.REWARDS,true)));
        // [U3/U6 | 지속 사용 진입] 현재 계정의 실제 기록만 표시한다.
        findViewById(R.id.home_journey).setOnClickListener(v->{
            renderJourneySummary();
            int next=(Integer)v.getTag();
            if(next==0)startNewFriend();
            else startActivity(new Intent(this,JourneyActivity.class).putExtra("friend_id",next));
        });
        findViewById(R.id.home_adventure).setOnClickListener(v->{
            renderJourneySummary();
            startActivity(new Intent(this,AdventureActivity.class)
                    .putExtra("friend_id",(Integer)findViewById(R.id.home_journey).getTag()));
        });
        View navigation=findViewById(R.id.bottom_navigation);
        navigation.setBackgroundResource(R.drawable.bg_reference_navbar);
        navigation.setPadding(dp(4),dp(4),dp(4),dp(4));
        renderHomeFriends();
        showWelcomeIfNeeded();
    }
    void renderJourneySummary(){
        TextView summary=findViewById(R.id.home_journey_summary);
        if(summary==null||db==null||!db.isOpen())return;
        Button open=findViewById(R.id.home_journey);
        TextView nextAction=findViewById(R.id.home_journey_next);
        int nextFriend;
        try(Cursor c=db.rawQuery("SELECT id FROM friends ORDER BY id LIMIT 1",null)){
            if(!c.moveToFirst()){
                summary.setText(R.string.journey_home_empty);
                nextAction.setVisibility(View.GONE);
                open.setText(R.string.journey_home_add_friend);
                open.setTag(0);
                return;
            }
            nextFriend=c.getInt(0);
        }
        String today=java.time.LocalDate.now().toString();
        kr.example.haliltalk.data.JourneyStore store=new kr.example.haliltalk.data.JourneyStore(db);
        kr.example.haliltalk.data.JourneyStore.Summary value=
                store.summary(0,today);
        summary.setText(getString(R.string.journey_home_summary,
                value.plannedToday,value.reviewedToday,value.activeDays7));
        kr.example.haliltalk.data.JourneyStore.Entry entry=store.nextEntry(today);
        nextAction.setVisibility(View.VISIBLE);
        if(entry==null){
            nextAction.setText(R.string.journey_next_first);
            open.setText(R.string.journey_plan);
        }else{
            nextFriend=entry.friend;
            try(Cursor c=db.rawQuery("SELECT name FROM friends WHERE id=?",new String[]{""+nextFriend})){
                if(c.moveToFirst()){
                    boolean current=today.equals(entry.day),pending="planned".equals(entry.outcome);
                    nextAction.setText(getString(!current?R.string.journey_next_return:
                            pending?R.string.journey_next_pending:R.string.journey_next_recorded,
                            c.getString(0),entry.action));
                    open.setText(!current?R.string.journey_plan:
                            pending?R.string.journey_continue:R.string.journey_view_record);
                }
            }
        }
        open.setTag(nextFriend);
    }
    void renderHomeFriends(){
        renderJourneySummary();
        LinearLayout friends=findViewById(R.id.friend_list);
        if(friends==null||db==null||!db.isOpen())return;
        friends.removeAllViews();
        // [U3/U6 | 읽음 표시] 실제 받은 메시지와 현재 계정의 읽음 기록으로만 집계한다.
        try(Cursor c=db.rawQuery("SELECT f.id,f.name,f.personality,f.xp,m.content,m.created,m.is_user,"
                +"(SELECT COUNT(*) FROM messages u WHERE u.friend=f.id AND u.is_user=0"
                +" AND NOT EXISTS(SELECT 1 FROM message_reads r WHERE r.message=u.id))"
                +" FROM friends f LEFT JOIN messages m ON m.id=(SELECT id FROM messages"
                +" WHERE friend=f.id ORDER BY created DESC,id DESC LIMIT 1)"
                +" ORDER BY COALESCE(m.created,0) DESC,f.id DESC",null)){
            if(c.getCount()==0){
                TextView empty=new TextView(this,null,0,R.style.ReferenceCopy);
                empty.setText(R.string.home_empty_friends);
                empty.setTextColor(getColor(R.color.reference_muted));empty.setGravity(Gravity.CENTER);
                empty.setPadding(dp(16),dp(24),dp(16),dp(24));friends.addView(empty);
            }
            while(c.moveToNext()){
                int id=c.getInt(0);String name=c.getString(1),person=c.getString(2);
                String preview=c.isNull(4)?person:c.getInt(6)==1?
                        getString(R.string.home_own_preview,c.getString(4)):c.getString(4);
                View row=getLayoutInflater().inflate(R.layout.row_friend,friends,false);
                row.setTag(id);
                ((TextView)row.findViewById(R.id.friend_label)).setText(name);
                ((TextView)row.findViewById(R.id.friend_preview)).setText(preview);
                TextView time=row.findViewById(R.id.friend_time);
                if(!c.isNull(5)&&c.getLong(5)>0)time.setText(homeMessageTime(c.getLong(5)));
                else time.setVisibility(View.GONE);
                int unread=c.getInt(7);
                TextView unreadBadge=row.findViewById(R.id.friend_unread);
                unreadBadge.setVisibility(unread==0?View.GONE:View.VISIBLE);
                unreadBadge.setText(unread>99?"99+":Integer.toString(unread));
                unreadBadge.setContentDescription(getString(R.string.home_unread_description,unread));
                showAppearance(row.findViewById(R.id.friend_character),id);
                row.setContentDescription(getString(R.string.home_conversation_description,name,person,preview)
                        +". "+getString(R.string.home_unread_description,unread));
                row.setOnClickListener(v->chat(id,name));friends.addView(row);
            }
        }
    }
    String homeMessageTime(long created){
        return KoreanUi.messageTime(created,System.currentTimeMillis(),java.time.ZoneId.systemDefault(),
                android.text.format.DateFormat.is24HourFormat(this));
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)ReferenceActions.systemBars(this);
        if(focused&&showingHome){renderJourneySummary();showWelcomeIfNeeded();}
        else if(focused&&!showingApps&&!showingCharacter)markVisibleChatRead();
    }
    void showWelcomeIfNeeded(){
        View card=findViewById(R.id.home_guide_card);
        if(card!=null)card.setVisibility(HelpGuide.isHomeComplete(this)?View.GONE:View.VISIBLE);
    }
    void apps(){
        showingHome=false;showingApps=true;showingCharacter=false;setContentView(R.layout.screen_apps);
        BottomNavigation.bind(this,R.id.nav_apps,this::navigateTo);
        ((CharacterView)findViewById(R.id.picker_character)).setAppearance("chat","none","none","none");
        findViewById(R.id.apps_back).setOnClickListener(v->home());
        findViewById(R.id.apps_continue).setOnClickListener(v->choose(selectedPackage,selectedLabel));
        findViewById(R.id.apps_continue).setEnabled(!selectedPackage.isEmpty());
        ListView appList=findViewById(R.id.app_list);
        Intent intent=new Intent(Intent.ACTION_MAIN);intent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> results=getPackageManager().queryIntentActivities(intent,0);
        allApps.clear();appNames.clear();Set<String> seen=new HashSet<>();
        for(ResolveInfo info:results){
            String pkg=info.activityInfo.packageName;
            if(pkg.equals(getPackageName())||!seen.add(pkg))continue;
            appNames.put(pkg,KoreanUi.appName(this,info));
            allApps.add(info);
        }
        allApps.sort(Comparator.comparing(x->appNames.get(x.activityInfo.packageName),
                java.text.Collator.getInstance(Locale.KOREAN)));
        appsAdapter=new BaseAdapter(){
            @Override public int getCount(){return visibleApps.size();}
            @Override public ResolveInfo getItem(int position){return visibleApps.get(position);}
            @Override public long getItemId(int position){return position;}
            @Override public View getView(int position,View recycled,ViewGroup parent){
                View row=recycled==null?getLayoutInflater().inflate(R.layout.row_app,parent,false):recycled;
                ResolveInfo info=getItem(position);
                ((ImageView)row.findViewById(R.id.app_icon)).setImageDrawable(info.loadIcon(getPackageManager()));
                ((TextView)row.findViewById(R.id.app_label)).setText(appNames.get(info.activityInfo.packageName));
                boolean selected=info.activityInfo.packageName.equals(selectedPackage);
                row.setSelected(selected);
                row.setBackgroundResource(selected?R.drawable.bg_selected_card:R.drawable.bg_card);
                ((ImageView)row.findViewById(R.id.app_selected)).setImageResource(selected?R.drawable.ic_check:R.drawable.ic_circle);
                row.setContentDescription(appNames.get(info.activityInfo.packageName)+(selected?" 선택됨":""));
                return row;
            }
        };
        appList.setAdapter(appsAdapter);appList.setEmptyView(findViewById(R.id.apps_empty));
        appList.setOnItemClickListener((parent,row,position,id)->{
            ResolveInfo info=visibleApps.get(position);
            selectedPackage=info.activityInfo.packageName;selectedLabel=appNames.get(selectedPackage);
            appsAdapter.notifyDataSetChanged();findViewById(R.id.apps_continue).setEnabled(true);
        });
        EditText search=findViewById(R.id.app_search);
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){filterApps(s.toString());}
            public void afterTextChanged(Editable s){}
        });
        search.setText(query);filterApps(query);
    }
    void filterApps(String query){
        this.query=query;
        String term=query.trim().toLowerCase(Locale.ROOT);visibleApps.clear();
        for(ResolveInfo info:allApps){
            if(appNames.get(info.activityInfo.packageName).toLowerCase(Locale.KOREAN).contains(term)
                    ||info.loadLabel(getPackageManager()).toString().toLowerCase(Locale.ROOT).contains(term)
                    ||info.activityInfo.packageName.toLowerCase(Locale.ROOT).contains(term))visibleApps.add(info);
        }
        appsAdapter.notifyDataSetChanged();
        ((TextView)findViewById(R.id.apps_count)).setText(getString(R.string.apps_count,allApps.size(),visibleApps.size()));
    }
    void navigateTo(int destination){
        if(destination==R.id.nav_friends||destination==R.id.nav_apps){
            if(destination==R.id.nav_friends)home();else apps();
            BottomNavigation.fadeBody(this);
        }else if(destination==R.id.nav_customize)
            startActivity(BottomNavigation.tabIntent(new Intent(this,CustomizationActivity.class)));
        else if(destination==R.id.nav_settings)
            startActivity(BottomNavigation.tabIntent(new Intent(this,SettingsActivity.class)));
    }
    void startNewFriend(){selectedPackage="";selectedLabel="";query="";apps();}
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);setIntent(intent);
        if(db==null||!db.isOpen())return;
        if(!openedDatabase.equals(kr.example.haliltalk.auth.AccountSession.databaseName(this))
                ||!kr.example.haliltalk.auth.AccountSession.isEntered(this)){requireSession();return;}
        if(openUsageNotification(intent))return;
        String destination=intent.getStringExtra("destination");
        if("new_friend".equals(destination))startNewFriend();
        else if("apps".equals(destination))apps();
        else if("home".equals(destination))home();
        BottomNavigation.animateTabArrival(this,intent);
    }
    void choose(String pkg,String name){
        Cursor c=db.rawQuery("SELECT id,name FROM friends WHERE package=?",new String[]{pkg});
        if(c.moveToFirst()){int id=c.getInt(0);String savedName=c.getString(1);c.close();chat(id,savedName);return;}c.close();
        if(pkg.isEmpty())return;
        selectedPackage=pkg;selectedLabel=name;nickname=name;
        character="chat";hat="none";face="none";prop="none";personality=0;accessoryTab=0;
        configureCharacter();
    }
    void configureCharacter(){
        showingHome=false;showingApps=false;showingCharacter=true;
        setContentView(R.layout.screen_character);
        ((TextView)findViewById(R.id.linked_app)).setText(getString(R.string.linked_app_format,selectedLabel));
        EditText name=findViewById(R.id.friend_name);name.setText(nickname);
        name.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){name.setError(null);}
            public void afterTextChanged(Editable s){}
        });
        findViewById(R.id.character_back).setOnClickListener(v->{nickname=name.getText().toString();apps();});
        findViewById(R.id.create_friend).setOnClickListener(v->createFriend());
        renderChoices();
    }
    void renderChoices(){
        ((CharacterView)findViewById(R.id.character_preview)).setAppearance(character,hat,face,prop);
        LinearLayout bases=findViewById(R.id.character_choices);
        for(int i=0;i<CharacterCatalog.CHARACTER_IDS.length;i++){
            String id=CharacterCatalog.CHARACTER_IDS[i];
            addChoice(bases,id,CharacterCatalog.CHARACTER_NAMES[i],id.equals(character),id,hat,face,prop,()->{character=id;renderChoices();});
        }
        LinearLayout tabs=findViewById(R.id.accessory_tabs);
        String[] tabNames={"모자","안경","소품"};
        for(int i=0;i<tabNames.length;i++){
            final int index=i;addChip(tabs,tabNames[i],accessoryTab==i,()->{accessoryTab=index;renderChoices();});
        }
        String[] ids=accessoryTab==0?CharacterCatalog.HAT_IDS:accessoryTab==1?CharacterCatalog.FACE_IDS:CharacterCatalog.PROP_IDS;
        String[] names=accessoryTab==0?CharacterCatalog.HAT_NAMES:accessoryTab==1?CharacterCatalog.FACE_NAMES:CharacterCatalog.PROP_NAMES;
        String selected=accessoryTab==0?hat:accessoryTab==1?face:prop;
        AccessoryGrid accessories=findViewById(R.id.accessory_choices);
        if(!Integer.valueOf(accessoryTab).equals(accessories.getTag())){accessories.removeAllViews();accessories.setTag(accessoryTab);}
        for(int i=0;i<ids.length;i++){
            String id=ids[i];
            addChoice(accessories,id,names[i],id.equals(selected),character,accessoryTab==0?id:hat,
                    accessoryTab==1?id:face,accessoryTab==2?id:prop,()->{
                        if(accessoryTab==0)hat=id;else if(accessoryTab==1)face=id;else prop=id;renderChoices();
                    });
        }
        LinearLayout people=findViewById(R.id.personality_choices);
        for(int i=0;i<personalities.length;i++){
            final int index=i;addChip(people,personalities[i],personality==i,()->{personality=index;renderChoices();});
        }
    }
    void addChip(LinearLayout parent,String label,boolean selected,Runnable action){
        Button chip=(Button)parent.findViewWithTag(label);
        if(chip==null){
            chip=new Button(this,null,0,R.style.SecondaryButton);chip.setTag(label);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT);
            params.setMarginEnd(dp(8));chip.setLayoutParams(params);parent.addView(chip);
        }
        chip.setText(selected?getString(R.string.selected_choice_format,label):label);chip.setSelected(selected);
        chip.setTextColor(getColor(selected?R.color.on_primary:R.color.ink));
        chip.setOnClickListener(v->action.run());
    }
    void addChoice(ViewGroup parent,String id,String label,boolean selected,String base,String h,String f,String p,Runnable action){
        View row=parent.findViewWithTag(id);
        if(row==null){row=getLayoutInflater().inflate(R.layout.row_choice,parent,false);parent.addView(row);}
        row.setTag(id);row.setSelected(selected);row.setContentDescription(label+(selected?" 선택됨":""));
        ((CharacterView)row.findViewById(R.id.choice_character)).setAppearance(base,h,f,p);
        boolean owned=CharacterCatalog.slotFor(id)==null||shopStore.owns(id);
        ((TextView)row.findViewById(R.id.choice_label)).setText(owned?label:getString(R.string.shop_locked,label,shopStore.price(id)));
        row.findViewById(R.id.choice_check).setVisibility(selected?View.VISIBLE:View.INVISIBLE);
        row.setOnClickListener(v->{
            if(CharacterCatalog.slotFor(id)==null||shopStore.owns(id))action.run();
            else new AlertDialog.Builder(this).setMessage(getString(R.string.shop_locked,label,shopStore.price(id)))
                    .setPositiveButton(R.string.wardrobe_open_catalog,(dialog,which)->
                            startActivity(new Intent(this,CustomizationActivity.class).putExtra("item_id",id)))
                    .setNegativeButton(android.R.string.cancel,null).show();
        });
    }
    void createFriend(){
        EditText field=findViewById(R.id.friend_name);String name=field.getText().toString().trim();
        if(name.isEmpty()){field.setError("친구 이름을 입력해 주세요.");field.requestFocus();return;}
        if(name.codePointCount(0,name.length())>20){field.setError("이름은 20자까지 입력해 주세요.");return;}
        if(!shopStore.owns(hat)||!shopStore.owns(face)||!shopStore.owns(prop)){
            Toast.makeText(this,R.string.shop_ownership_needed,Toast.LENGTH_SHORT).show();return;
        }
        try(Cursor existing=db.rawQuery("SELECT id,name FROM friends WHERE package=?",new String[]{selectedPackage})){
            if(existing.moveToFirst()){chat(existing.getInt(0),existing.getString(1));return;}
        }
        ContentValues values=new ContentValues();values.put("package",selectedPackage);
        values.put("name",name);values.put("personality",personalities[personality]);
        int id;
        db.beginTransaction();
        try{
            id=(int)db.insertOrThrow("friends",null,values);
            ContentValues appearance=new ContentValues();appearance.put("friend",id);appearance.put("character",character);
            appearance.put("hat",hat);appearance.put("face",face);appearance.put("prop",prop);
            db.insertOrThrow("appearance",null,appearance);
            save(id,"안녕! 이제 우리 친구야.\n오늘은 어땠어?",false);db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        ((android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(field.getWindowToken(),0);
        chat(id,name);
        pendingUsageFriend=id;pendingUsageAccount=openedDatabase;pendingUsagePackage=selectedPackage;
        pendingUsageGeneration=kr.example.haliltalk.auth.AccountSession.generation();
        if(resumed)openUsageOnboarding();
    }
    private void openUsageOnboarding(){
        if(pendingUsageFriend<=0)return;
        long id=pendingUsageFriend;pendingUsageFriend=0;
        if(!kr.example.haliltalk.auth.AccountSession.isEntered(this)
                ||pendingUsageGeneration!=kr.example.haliltalk.auth.AccountSession.generation()
                ||!openedDatabase.equals(pendingUsageAccount)
                ||!openedDatabase.equals(kr.example.haliltalk.auth.AccountSession.databaseName(this)))return;
        try(Cursor row=db.rawQuery("SELECT id FROM friends WHERE id=? AND package=?",
                new String[]{Long.toString(id),pendingUsagePackage})){
            if(!row.moveToFirst())return;
        }
        startActivity(new Intent(this,UsageThresholdActivity.class).putExtra("friend_id",id)
                .putExtra(UsageThresholdActivity.ONBOARDING,true)
                .putExtra(UsageThresholdActivity.ACCOUNT,openedDatabase));
    }
    void showAppearance(CharacterView view,int id){
        try(Cursor cursor=db.rawQuery("SELECT character,hat,face,body,back,prop FROM appearance WHERE friend=?",new String[]{""+id})){
            if(cursor.moveToFirst())view.setAppearance(cursor.getString(0),cursor.getString(1),cursor.getString(2),cursor.getString(3),cursor.getString(4),cursor.getString(5));
            else view.setAppearance("chat","none","none","none");
        }
    }
    int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    void save(int id,String s,boolean user){ContentValues v=new ContentValues();v.put("friend",id);v.put("content",s);v.put("is_user",user?1:0);v.put("created",System.currentTimeMillis());db.insertOrThrow("messages",null,v);}
    boolean hasUsage(){return ((AppOpsManager)getSystemService(APP_OPS_SERVICE)).checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,android.os.Process.myUid(),getPackageName())==AppOpsManager.MODE_ALLOWED;}
    void usage(){
        if(!hasUsage()){
            new AlertDialog.Builder(this).setTitle("사용 시간 조회 권한")
                    .setMessage("선택한 앱의 사용 시간 조회에 필요해요.\n권한 없이도 채팅할 수 있어요.")
                    .setPositiveButton("설정 열기",(d,w)->startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)))
                    .setNegativeButton("나중에",null).show();return;
        }
        Cursor c=db.rawQuery("SELECT package FROM friends WHERE id=?",new String[]{""+friendId});
        if(!c.moveToFirst()){c.close();return;}String pkg=c.getString(0);c.close();
        Calendar start=Calendar.getInstance();start.set(Calendar.HOUR_OF_DAY,0);start.set(Calendar.MINUTE,0);
        start.set(Calendar.SECOND,0);start.set(Calendar.MILLISECOND,0);
        UsageStatsManager manager=(UsageStatsManager)getSystemService(USAGE_STATS_SERVICE);
        Map<String,UsageStats> data=manager.queryAndAggregateUsageStats(start.getTimeInMillis(),System.currentTimeMillis());
        UsageStats stats=data==null?null:data.get(pkg);
        String result=stats==null?"조회 가능한 사용 기록이 없어요. 사용하지 않았다고 단정할 수는 없어요."
                :friendName+" 사용 시간: 약 "+stats.getTotalTimeInForeground()/60000+"분";
        new AlertDialog.Builder(this).setTitle("오늘의 사용 시간")
                .setMessage(result+"\n\n시스템 집계는 실제와 다를 수 있어요.\n사용한 내용은 알 수 없어요.")
                .setPositiveButton("닫기",null).show();
    }
    void chat(int id,String name){
        kr.example.haliltalk.data.UsageGoalConversationStore.ensureSchema(db);
        replyCheckInId=0;
        friendId=id;friendName=name;showingHome=false;showingApps=false;showingCharacter=false;setContentView(R.layout.screen_chat);
        ((TextView)findViewById(R.id.chat_title)).setText(name);
        showAppearance(findViewById(R.id.chat_character),id);
        findViewById(R.id.back_home).setOnClickListener(v->home());
        findViewById(R.id.chat_more).setOnClickListener(v->showChatOptions(id));
        findViewById(R.id.check_usage).setOnClickListener(v->usage());
        findViewById(R.id.open_goals).setOnClickListener(v->startActivity(
                new Intent(this,GoalsActivity.class).putExtra("friend_id",id)));
        findViewById(R.id.checkin_reply_clear).setOnClickListener(v->clearCheckIn());
        View help=findViewById(R.id.chat_help);
        if(help!=null)help.setOnClickListener(v->HelpGuide.show(this,"chat"));
        bindGoalReply(R.id.checkin_done);
        bindGoalReply(R.id.checkin_more);
        bindGoalReply(R.id.checkin_leisure);
        bindGoalReply(R.id.checkin_mute);
        bindGoalReply(R.id.checkin_goal_confirm);
        bindGoalReply(R.id.checkin_goal_cancel);
        bindGoalReply(R.id.checkin_finished);
        bindGoalReply(R.id.checkin_not_yet);
        findViewById(R.id.retry_message).setOnClickListener(v->withAiConsent(()->chatController.retry(id)));
        findViewById(R.id.cancel_request).setOnClickListener(v->chatController.cancelFailed(id));
        EditText input=findViewById(R.id.message_input);
        ScrollView scroll=findViewById(R.id.chat_scroll);
        scroll.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
            int oldHeight=ob-ot;
            if(oldHeight>0 && oldHeight!=b-t && scroll.getScrollY()+oldHeight>=scroll.getChildAt(0).getHeight()-dp(2))
                scroll.post(()->scroll.scrollTo(0,scroll.getChildAt(0).getHeight()));
        });
        input.setOnEditorActionListener((v,action,event)->{
            if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_SEND)return false;
            View send=findViewById(R.id.send_message);
            if(send.isEnabled())send.performClick();
            return true;
        });
        findViewById(R.id.send_message).setOnClickListener(v->{
            String message=input.getText().toString().trim();if(message.isEmpty())return;
            if(message.length()>ChatController.MAX_MESSAGE_CHARS){input.setError(getString(R.string.ai_message_too_long));return;}
            kr.example.haliltalk.data.UsageGoalConversationStore.State active=activeUsageGoal();
            long target=replyCheckInId!=0?replyCheckInId:active==null?0:active.checkInMessage;
            if(chatController.openRequest(id)==null&&new kr.example.haliltalk.data.UsageGoalConversationStore(db)
                    .replyFromComposer(id,java.time.LocalDate.now().toString(),target,message,
                            System.currentTimeMillis(),usageGoalEnabled())){
                input.setText("");clearCheckIn();refreshChat();return;
            }
            withAiConsent(()->{
                boolean sent=target==0?chatController.send(id,message):chatController.send(id,message,target);
                if(sent){input.setText("");if(active!=null&&target!=0)selectCheckIn(target);else clearCheckIn();refreshChat();}
            });
        });
        refreshChat();
    }
    private void clearCheckIn(){
        replyCheckInId=0;
        findViewById(R.id.checkin_reply_bar).setVisibility(View.GONE);
        renderGoalReplies();
    }
    private void selectCheckIn(long id){
        try(Cursor row=db.rawQuery("SELECT m.content FROM messages m WHERE m.id=? AND m.friend=? AND m.is_user=0"
                +" AND (EXISTS(SELECT 1 FROM usage_checkins u WHERE u.message=m.id AND u.friend=m.friend)"
                +" OR EXISTS(SELECT 1 FROM usage_followups u WHERE u.message=m.id AND u.friend=m.friend))",
                new String[]{Long.toString(id),Integer.toString(friendId)})){
            if(!row.moveToFirst()){clearCheckIn();return;}
            replyCheckInId=id;
            ((TextView)findViewById(R.id.checkin_reply_hint)).setText(getString(R.string.checkin_reply_hint,row.getString(0)));
            findViewById(R.id.checkin_reply_bar).setVisibility(View.VISIBLE);
            renderGoalReplies();
        }
    }
    private boolean usageGoalEnabled(){
        if(db==null||!db.isOpen()||openedDatabase==null
                ||!kr.example.haliltalk.auth.AccountSession.isEntered(this)
                ||kr.example.haliltalk.auth.AccountSession.isAuthenticating()
                ||!openedDatabase.equals(kr.example.haliltalk.auth.AccountSession.databaseName(this)))return false;
        try(Cursor row=db.rawQuery("SELECT package FROM friends WHERE id=?",new String[]{""+friendId})){
            return row.moveToFirst()&&UsageThresholdNotifications.configuredMinutes(this,friendId,row.getString(0))>0;
        }
    }
    private boolean replyToUsageGoal(String message,long target){
        return new kr.example.haliltalk.data.UsageGoalConversationStore(db).reply(friendId,
                java.time.LocalDate.now().toString(),target,message,System.currentTimeMillis(),usageGoalEnabled());
    }
    private void bindGoalReply(int viewId){
        findViewById(viewId).setOnClickListener(v->{
            Object source=v.getTag();
            if(!v.isShown()||!(source instanceof Long)||chatController.openRequest(friendId)!=null)return;
            String text=((TextView)v).getText().toString();
            if(getString(R.string.usage_reply).equals(text)){
                if(!usageGoalEnabled()){renderGoalReplies();return;}
                selectCheckIn((Long)source);
                EditText input=findViewById(R.id.message_input);
                input.requestFocus();
                getSystemService(android.view.inputmethod.InputMethodManager.class)
                        .showSoftInput(input,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            }else if(replyToUsageGoal(text,(Long)source)){
                clearCheckIn();refreshChat();chatController.refreshLocalHistory();
            }else renderGoalReplies();
        });
    }
    private void showGoalReply(int viewId,String text,long source){
        TextView reply=findViewById(viewId);
        reply.setText(text);reply.setTag(source);reply.setVisibility(View.VISIBLE);
    }
    private void renderGoalReplies(){
        View quick=findViewById(R.id.checkin_quick_replies);
        if(quick==null)return;
        View confirm=findViewById(R.id.checkin_goal_replies);
        View outcome=findViewById(R.id.checkin_outcome_replies);
        quick.setVisibility(View.GONE);confirm.setVisibility(View.GONE);outcome.setVisibility(View.GONE);
        for(int id:new int[]{R.id.checkin_done,R.id.checkin_more,R.id.checkin_leisure,R.id.checkin_mute}){
            findViewById(id).setVisibility(View.GONE);findViewById(id).setTag(null);
        }
        kr.example.haliltalk.data.UsageGoalConversationStore.State state=activeUsageGoal();
        if(state==null)return;
        String pkg;
        try(Cursor friend=db.rawQuery("SELECT package FROM friends WHERE id=?",new String[]{""+friendId})){
            if(!friend.moveToFirst())return;
            pkg=friend.getString(0);
        }
        if("initial".equals(state.stage)){
            quick.setVisibility(View.VISIBLE);
            showGoalReply(R.id.checkin_done,kr.example.haliltalk.data.UsageConversationCopy.done(pkg),state.checkInMessage);
            showGoalReply(R.id.checkin_mute,kr.example.haliltalk.data.UsageConversationCopy.mute(),state.checkInMessage);
            showGoalReply(R.id.checkin_more,getString(R.string.usage_reply),state.checkInMessage);
        }else if("choose_duration".equals(state.stage)||"asking".equals(state.stage)){
            quick.setVisibility(View.VISIBLE);
            if(state.reminderMinutes>0){
                showGoalReply(R.id.checkin_done,getString(R.string.checkin_ask_then),state.checkInMessage);
                showGoalReply(R.id.checkin_more,getString(R.string.checkin_decline_reminder),state.checkInMessage);
            }else showGoalReply(R.id.checkin_more,getString(R.string.usage_reply),state.checkInMessage);
            showGoalReply(R.id.checkin_mute,kr.example.haliltalk.data.UsageConversationCopy.mute(),state.checkInMessage);
        }else if("extension_set".equals(state.stage)||"extension_followup".equals(state.stage)){
            quick.setVisibility(View.VISIBLE);
            if("extension_followup".equals(state.stage))
                showGoalReply(R.id.checkin_done,kr.example.haliltalk.data.UsageConversationCopy.done(pkg),state.checkInMessage);
            showGoalReply(R.id.checkin_mute,kr.example.haliltalk.data.UsageConversationCopy.mute(),state.checkInMessage);
        }else if("unanswered_followup".equals(state.stage)){
            quick.setVisibility(View.VISIBLE);
            showGoalReply(R.id.checkin_done,kr.example.haliltalk.data.UsageConversationCopy.done(pkg),state.checkInMessage);
            showGoalReply(R.id.checkin_more,getString(R.string.usage_reply),state.checkInMessage);
            showGoalReply(R.id.checkin_mute,kr.example.haliltalk.data.UsageConversationCopy.mute(),state.checkInMessage);
        }else if("proposed".equals(state.stage)){
            confirm.setVisibility(View.VISIBLE);
            ((TextView)findViewById(R.id.checkin_goal_preview)).setText(getString(R.string.checkin_goal_preview,state.goal));
            findViewById(R.id.checkin_goal_confirm).setTag(state.checkInMessage);
            findViewById(R.id.checkin_goal_cancel).setTag(state.checkInMessage);
        }else if("followup".equals(state.stage)){
            outcome.setVisibility(View.VISIBLE);
            findViewById(R.id.checkin_finished).setTag(state.checkInMessage);
            findViewById(R.id.checkin_not_yet).setTag(state.checkInMessage);
        }
    }
    private kr.example.haliltalk.data.UsageGoalConversationStore.State activeUsageGoal(){
        if(!usageGoalEnabled()||chatController.openRequest(friendId)!=null)return null;
        kr.example.haliltalk.data.UsageGoalConversationStore.State state=
                new kr.example.haliltalk.data.UsageGoalConversationStore(db).state(friendId,
                        java.time.LocalDate.now().toString(),replyCheckInId);
        if(state==null||"closed".equals(state.stage)||"confirmed".equals(state.stage))return null;
        if(("initial".equals(state.stage)||"followup".equals(state.stage)
                ||"extension_followup".equals(state.stage)||"unanswered_followup".equals(state.stage))&&replyCheckInId==0){
            try(Cursor latest=db.rawQuery("SELECT id FROM messages WHERE friend=? ORDER BY id DESC LIMIT 1",
                    new String[]{""+friendId})){
                if(!latest.moveToFirst()||latest.getLong(0)!=state.checkInMessage)return null;
            }
        }
        return state;
    }
    private void showChatOptions(int id){
        View menu=getLayoutInflater().inflate(R.layout.dialog_chat_options,null);
        try(Cursor person=db.rawQuery("SELECT personality FROM friends WHERE id=?",new String[]{""+id})){
            if(person.moveToFirst())((TextView)menu.findViewById(R.id.chat_personality)).setText(person.getString(0));
        }
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(R.string.chat_more).setView(menu)
                .setNegativeButton(android.R.string.cancel,null).create();
        menu.findViewById(R.id.check_usage).setOnClickListener(v->{dialog.dismiss();usage();});
        menu.findViewById(R.id.open_usage_alert).setOnClickListener(v->{dialog.dismiss();startActivity(
                new Intent(this,UsageThresholdActivity.class).putExtra("friend_id",(long)id));});
        menu.findViewById(R.id.open_goals).setOnClickListener(v->{dialog.dismiss();startActivity(
                new Intent(this,GoalsActivity.class).putExtra("friend_id",id));});
        menu.findViewById(R.id.ai_notice).setOnClickListener(v->{dialog.dismiss();showAiConsent(null);});
        menu.findViewById(R.id.chat_help).setOnClickListener(v->{dialog.dismiss();HelpGuide.show(this,"chat");});
        chatOptions=dialog;dialog.show();
    }
    void withAiConsent(Runnable action){
        if(!chatController.isConfigured()){refreshChat();return;}
        if(chatController.hasConsent())action.run();else showAiConsent(action);
    }
    void showAiConsent(Runnable action){
        if(consentDialog!=null&&consentDialog.isShowing())return;
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(R.string.ai_consent_title)
                .setMessage(R.string.ai_consent_body)
                .setNegativeButton(R.string.ai_later,null);
        if(chatController.hasConsent()){
            dialog.setPositiveButton(R.string.ai_close,null)
                    .setNeutralButton(R.string.ai_revoke,(d,w)->chatController.setConsent(false));
        }else dialog.setPositiveButton(R.string.ai_agree,(d,w)->{
            chatController.setConsent(true);if(action!=null)action.run();
        });
        consentDialog=dialog.create();consentDialog.show();
    }
    void refreshChat(){
        LinearLayout messages=findViewById(R.id.message_list);if(messages==null)return;
        ScrollView scroll=findViewById(R.id.chat_scroll);
        boolean atLatest=!scroll.canScrollVertically(1);
        messages.removeAllViews();
        displayedMessageId=0;
        try(Cursor c=db.rawQuery("SELECT m.content,m.is_user,"
                +"EXISTS(SELECT 1 FROM chat_requests r WHERE r.reply_message=m.id AND r.state='complete'),m.id,"
                +"(EXISTS(SELECT 1 FROM usage_checkins u WHERE u.message=m.id AND u.friend=m.friend)"
                +" OR EXISTS(SELECT 1 FROM usage_followups u WHERE u.message=m.id AND u.friend=m.friend)),"
                +"EXISTS(SELECT 1 FROM usage_goal_messages g WHERE g.message=m.id),m.created"
                +" FROM messages m WHERE m.friend=? ORDER BY m.id",new String[]{""+friendId})){
            while(c.moveToNext()){
                boolean checkIn=c.getInt(4)==1;
                TextView bubble=addMessage(messages,c.getString(0),c.getInt(1)==1,
                        c.getInt(2)==1||checkIn||c.getInt(5)==1?friendName:friendName+getString(R.string.ai_local_history),
                        c.getLong(6));
                if(checkIn){
                    long id=c.getLong(3);
                    bubble.setContentDescription(getString(R.string.checkin_bubble_action,bubble.getText()));
                    bubble.setOnClickListener(v->selectCheckIn(id));
                }
                displayedMessageId=c.getLong(3);
            }
        }
        ChatController.Request request=chatController.openRequest(friendId);
        boolean pending=request!=null&&request.state.equals("pending");
        boolean failed=request!=null&&request.state.equals("failed");
        int status=failed?("interrupted".equals(request.error)?R.string.ai_interrupted:
                        "quota".equals(request.error)?R.string.ai_quota:
                        "configuration".equals(request.error)?R.string.ai_rollout_blocked:
                        "timeout".equals(request.error)?R.string.ai_timeout:R.string.ai_failed):
                !pending&&!chatController.isConfigured()?R.string.ai_not_configured:0;
        TextView statusView=findViewById(R.id.ai_status);
        if(status!=0)statusView.setText(status);
        statusView.setVisibility(status==0?View.GONE:View.VISIBLE);
        findViewById(R.id.ai_progress).setVisibility(pending?View.VISIBLE:View.GONE);
        findViewById(R.id.retry_message).setVisibility(failed?View.VISIBLE:View.GONE);
        findViewById(R.id.retry_message).setEnabled(chatController.isConfigured());
        findViewById(R.id.cancel_request).setVisibility(failed?View.VISIBLE:View.GONE);
        boolean localReply=activeUsageGoal()!=null;
        findViewById(R.id.send_message).setEnabled(request==null&&(chatController.isConfigured()||localReply));
        renderGoalReplies();
        if(atLatest)scroll.post(()->scroll.scrollTo(0,scroll.getChildAt(0).getHeight()));
        markVisibleChatRead();
    }
    private void markVisibleChatRead(){
        final View messages=findViewById(R.id.message_list);
        if(messages==null||db==null)return;
        final int shownFriend=friendId;
        final long boundary=displayedMessageId;
        // [U3 | 읽음 동작] 뒤로 이동·백그라운드·다른 방·표시 이후 응답은 읽음 처리하지 않는다.
        ViewTreeObserver observer=messages.getViewTreeObserver();
        observer.addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener(){
            @Override public void onGlobalLayout(){
            if(observer.isAlive())observer.removeOnGlobalLayoutListener(this);
            if(!resumed||isFinishing()||showingHome||showingApps||showingCharacter
                    ||friendId!=shownFriend||findViewById(R.id.message_list)!=messages
                    ||!getWindow().getDecorView().hasWindowFocus()||!messages.isShown()
                    ||messages.getWidth()==0||messages.getHeight()==0||boundary==0||!db.isOpen())return;
            try{new kr.example.haliltalk.data.MessageReadStore(db).markReadThrough(shownFriend,boundary);}
            catch(SQLiteException error){TextView status=findViewById(R.id.ai_status);
                status.setText(R.string.read_state_failed);status.setVisibility(View.VISIBLE);}
            }
        });
        messages.requestLayout();
    }
    TextView addMessage(LinearLayout parent,String message,boolean user,String name,long created){
        LinearLayout row=(LinearLayout)getLayoutInflater().inflate(R.layout.row_message,parent,false);
        row.setGravity(user?Gravity.END:Gravity.START);
        row.setPaddingRelative(user?dp(36):0,0,user?0:dp(36),0);
        TextView sender=row.findViewById(R.id.message_sender);
        sender.setVisibility(user?View.GONE:View.VISIBLE);
        if(!user)sender.setText(name);
        TextView bubble=row.findViewById(R.id.message_text);
        bubble.setText(message);
        TextView timestamp=row.findViewById(R.id.message_time);
        if(created>0)timestamp.setText(homeMessageTime(created));
        else timestamp.setVisibility(View.GONE);
        if(user){
            LinearLayout line=row.findViewById(R.id.message_line);
            line.bringChildToFront(bubble);
            LinearLayout.LayoutParams spacing=(LinearLayout.LayoutParams)timestamp.getLayoutParams();
            spacing.setMarginEnd(spacing.getMarginStart());
            spacing.setMarginStart(0);
            timestamp.setLayoutParams(spacing);
            bubble.setContentDescription(getString(R.string.chat_own_message,message));
        }
        bubble.setBackgroundResource(user?R.drawable.bg_own_bubble:R.drawable.bg_bubble);
        bubble.setTextColor(getColor(user?R.color.on_primary:R.color.ink));
        parent.addView(row);
        return bubble;
    }
    @Override public void onBackPressed(){if(showingHome) super.onBackPressed(); else if(showingCharacter)apps();else home();}
    @Override protected void onStart(){
        super.onStart();
        if(db==null||!kr.example.haliltalk.auth.AccountSession.isEntered(this)
                ||!openedDatabase.equals(kr.example.haliltalk.auth.AccountSession.databaseName(this))){
            requireSession();return;
        }
        UsageThresholdNotifications.reschedule(this);
        if(showingHome)home();
        else if(showingCharacter)renderChoices();
        else if(!showingApps&&!showingCharacter)showAppearance(findViewById(R.id.chat_character),friendId);
        chatController.addListener(chatChanged);chatChanged.run();
    }
    private boolean openUsageNotification(Intent intent){
        if(!"usage_chat".equals(intent.getStringExtra("destination")))return false;
        if(!kr.example.haliltalk.auth.AccountSession.isEntered(this)
                ||!kr.example.haliltalk.auth.AccountSession.databaseName(this).equals(
                        intent.getStringExtra(UsageThresholdNotifications.ACCOUNT)))return false;
        try(Cursor row=db.rawQuery("SELECT id,name FROM friends WHERE id=? AND package=?",
                new String[]{Long.toString(intent.getLongExtra("friend_id",0)),
                        intent.getStringExtra(UsageThresholdNotifications.PACKAGE)})){
            if(!row.moveToFirst())return false;
            if(friendId!=row.getInt(0)||findViewById(R.id.message_input)==null)
                chat(row.getInt(0),row.getString(1));
            else refreshChat(); // Don't erase a draft in the already-open room.
            if(intent.hasExtra("usage_message_id"))selectCheckIn(intent.getLongExtra("usage_message_id",0));
            return true;
        }
    }
    private void requireSession(){
        startActivity(new Intent(this,LoginActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));finish();
    }
    @Override protected void onResume(){super.onResume();resumed=true;markVisibleChatRead();openUsageOnboarding();updateUsageRewardLink();}

    private void updateUsageRewardLink(){
        View link=findViewById(R.id.home_usage_reward);
        if(showingHome&&link!=null&&openedDatabase!=null
                &&openedDatabase.equals(kr.example.haliltalk.auth.AccountSession.databaseName(this)))
            link.setVisibility(UsageThresholdNotifications.enabledRuleCount(this)>0?View.VISIBLE:View.GONE);
    }
    @Override protected void onPause(){resumed=false;super.onPause();}
    @Override protected void onStop(){if(chatController!=null)chatController.removeListener(chatChanged);super.onStop();}
    @Override protected void onDestroy(){
        if(personalityDialog!=null)personalityDialog.dismiss();
        if(consentDialog!=null)consentDialog.dismiss();
        if(chatOptions!=null)chatOptions.dismiss();
        if(db!=null)db.close();super.onDestroy();
    }
}
