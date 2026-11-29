package kr.example.haliltalk;

import android.app.AlertDialog;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import kr.example.haliltalk.character.CharacterCatalog;
import kr.example.haliltalk.auth.AccountSession;
import kr.example.haliltalk.character.CharacterView;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.shop.DemoShopStore;
import kr.example.haliltalk.shop.ShopCatalog;
import kr.example.haliltalk.shop.ShopCollectionStore;
import kr.example.haliltalk.shop.CoinLedger;

public final class ShopActivity extends FeatureActivity {
    SQLiteDatabase db;
    DemoShopStore store;
    ShopCollectionStore collectionStore;
    String collectionTarget;
    boolean collectionAlbumOpen;
    boolean collectionWishlistOpen;
    boolean filtersOpen;
    String selected="crown", base="chat";
    int category, theme, ownership, friendId;
    String openedDatabase;
    long openedGeneration;
    View header;
    final ArrayList<String> visibleItems=new ArrayList<>();
    BaseAdapter adapter;
    AlertDialog purchaseDialog, friendDialog, collectionDialog, characterDialog, historyDialog;

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        openedDatabase=AccountSession.databaseName(this);openedGeneration=AccountSession.generation();
        db=new FriendsDatabase(this).getWritableDatabase();store=new DemoShopStore(db);
        collectionStore=new ShopCollectionStore(db);
        friendId=getIntent().getIntExtra("friend_id",0);
        if(state!=null){
            selected=state.getString("selected","crown");base=state.getString("base","chat");category=state.getInt("category");
            theme=state.getInt("theme");ownership=state.getInt("ownership");
            collectionAlbumOpen=state.getBoolean("collection_album_open");
            collectionWishlistOpen=state.getBoolean("wishlist_open");
            filtersOpen=state.getBoolean("filters_open");
        }
        else if(CharacterCatalog.slotFor(getIntent().getStringExtra("item_id"))!=null)selected=getIntent().getStringExtra("item_id");
        setContentView(R.layout.screen_shop);
        findViewById(R.id.open_settings).setOnClickListener(v->openSettings());
        findViewById(R.id.shop_help).setOnClickListener(v->HelpGuide.show(this,"shop"));
        findViewById(R.id.shop_back).setOnClickListener(v->finish());
        BottomNavigation.bind(this,R.id.nav_shop,destination->{
            if(destination==R.id.nav_customize&&getIntent().getBooleanExtra("wardrobe_return",false)){
                setResult(RESULT_CANCELED,new Intent().putExtra(BottomNavigation.EXTRA_RETURN_BY_TAB,true));
                BottomNavigation.finishTab(this);
            }
            else navigateFeature(destination);
        });
        BottomNavigation.animateTabArrival(this,getIntent());
        ListView list=findViewById(R.id.shop_list);
        header=getLayoutInflater().inflate(R.layout.view_shop_header,list,false);
        header.findViewById(R.id.shop_stage).setClipToOutline(true);
        header.findViewById(R.id.shop_filters_toggle).setOnClickListener(v->{
            filtersOpen=!filtersOpen;renderFilters();
        });
        header.findViewById(R.id.collection_set).setOnClickListener(v->setCollectionTarget());
        header.findViewById(R.id.collection_clear).setOnClickListener(v->changeCollectionTarget(null));
        header.findViewById(R.id.collection_reveal).setOnClickListener(v->revealCollectionTarget());
        header.findViewById(R.id.collection_earn).setOnClickListener(v->openCollectionQuest());
        header.findViewById(R.id.shop_history).setOnClickListener(v->showHistory());
        header.findViewById(R.id.collection_wishlist_toggle).setOnClickListener(v->{
            collectionWishlistOpen=!collectionWishlistOpen;renderCollection();
        });
        header.findViewById(R.id.collection_action).setOnClickListener(v->{
            if(!currentAccount()||collectionTarget==null)return;
            revealCollectionTarget();
            if(store.owns(selected))tryOn();else confirmPurchase();
        });
        header.findViewById(R.id.collection_album_toggle).setOnClickListener(v->{
            collectionAlbumOpen=!collectionAlbumOpen;renderCollection();
        });
        header.findViewById(R.id.shop_character).setOnClickListener(v->characterDialog=new AlertDialog.Builder(this)
                .setTitle(R.string.character_selection).setSingleChoiceItems(CharacterCatalog.CHARACTER_NAMES,
                        java.util.Arrays.asList(CharacterCatalog.CHARACTER_IDS).indexOf(base),(dialog,index)->{
                    base=CharacterCatalog.CHARACTER_IDS[index];dialog.dismiss();refresh();
                }).setNegativeButton(android.R.string.cancel,null).show());
        findViewById(R.id.shop_buy).setOnClickListener(v->{
            if(selected!=null&&visibleItems.contains(selected)&&store.owns(selected))tryOn();
            else confirmPurchase();
        });
        bindFilter(R.id.shop_theme,R.array.shop_themes,theme,true);
        bindFilter(R.id.shop_filter,R.array.shop_filters,ownership,false);
        list.addHeaderView(header,null,false);
        adapter=new BaseAdapter(){
            public int getCount(){return visibleItems.size();}
            public String getItem(int position){return visibleItems.get(position);}
            public long getItemId(int position){return position;}
            public View getView(int position,View recycled,ViewGroup parent){
                View row=recycled==null?getLayoutInflater().inflate(R.layout.row_shop,parent,false):recycled;
                String id=getItem(position);row.setTag(id);
                row.setBackgroundResource(id.equals(selected)?R.drawable.bg_selected_card:R.drawable.bg_card);
                preview(row.findViewById(R.id.shop_row_character),id);
                ((TextView)row.findViewById(R.id.shop_row_name)).setText(CharacterCatalog.itemName(id));
                ((TextView)row.findViewById(R.id.shop_row_description)).setText(itemDescription(id));
                ((TextView)row.findViewById(R.id.shop_row_price)).setText(store.owns(id)?getString(R.string.shop_owned):getString(R.string.shop_price,store.price(id)));
                row.findViewById(R.id.shop_row_check).setVisibility(id.equals(selected)?View.VISIBLE:View.INVISIBLE);
                return row;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent,row,position,id)->{
            int index=position-list.getHeaderViewsCount();
            if(index>=0&&index<visibleItems.size()){selected=visibleItems.get(index);refresh();}
        });
        renderCategories();refresh();
        if(state!=null&&state.getBoolean("purchase_open"))confirmPurchase();
        if(state!=null&&state.getBoolean("history_open"))showHistory();
    }

    void bindFilter(int id,int entries,int selection,boolean themes){
        Spinner spinner=header.findViewById(id);
        ArrayAdapter<CharSequence> choices=ArrayAdapter.createFromResource(this,entries,android.R.layout.simple_spinner_item);
        choices.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(choices);spinner.setSelection(selection);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,View view,int position,long itemId){
                if(themes?theme==position:ownership==position)return;
                if(themes)theme=position;else ownership=position;
                refresh();
            }
            public void onNothingSelected(AdapterView<?> parent){}
        });
    }

    String itemDescription(String id){
        return getResources().getStringArray(R.array.shop_item_descriptions)[ShopCatalog.descriptionIndex(id)];
    }

    void preview(CharacterView view,String item){
        String slot=CharacterCatalog.slotFor(item);
        view.setAppearance(base,"hat".equals(slot)?item:"none","face".equals(slot)?item:"none",
                "body".equals(slot)?item:"none","back".equals(slot)?item:"none","prop".equals(slot)?item:"none");
    }

    void renderCategories(){
        LinearLayout tabs=header.findViewById(R.id.shop_categories);tabs.removeAllViews();
        String[] names=getResources().getStringArray(R.array.shop_categories);
        for(int i=0;i<names.length;i++){
            int index=i;Button tab=new Button(this,null,0,R.style.SecondaryButton);
            tab.setText(category==i?getString(R.string.selected_choice_format,names[i]):names[i]);
            tab.setSelected(category==i);tab.setTextColor(getColor(category==i?R.color.on_primary:R.color.ink));
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,-2);
            params.setMarginEnd(Math.round(8*getResources().getDisplayMetrics().density));tabs.addView(tab,params);
            tab.setOnClickListener(v->{category=index;renderCategories();refresh();});
        }
    }

    void refresh(){
        renderFilters();
        int balance=store.balance(),ownedCount=0;
        visibleItems.clear();
        for(String id:CharacterCatalog.allAccessoryIds()){
            boolean owned=store.owns(id);if(owned)ownedCount++;
            if(ShopCatalog.matches(id,theme,category,ownership,owned,store.price(id),balance))visibleItems.add(id);
        }
        if(!visibleItems.contains(selected))selected=visibleItems.isEmpty()?null:visibleItems.get(0);
        ((TextView)header.findViewById(R.id.shop_balance)).setText(getString(R.string.shop_balance,balance));
        ((TextView)header.findViewById(R.id.shop_collection)).setText(getString(R.string.shop_collection,ownedCount,CharacterCatalog.allAccessoryIds().length));
        ((Button)header.findViewById(R.id.shop_character)).setText(getString(R.string.shop_preview_character,CharacterCatalog.nameFor(base)));
        ((TextView)header.findViewById(R.id.shop_selected_name)).setText(selected==null?getString(R.string.shop_select_item):CharacterCatalog.itemName(selected));
        ((TextView)header.findViewById(R.id.shop_selected_description)).setText(selected==null?"":itemDescription(selected));
        preview(header.findViewById(R.id.shop_preview),selected);
        ((TextView)header.findViewById(R.id.shop_theme_description)).setText(getResources().getStringArray(R.array.shop_theme_descriptions)[theme]);
        ((TextView)header.findViewById(R.id.shop_results)).setText(getString(R.string.shop_results,visibleItems.size()));
        header.findViewById(R.id.shop_empty).setVisibility(visibleItems.isEmpty()?View.VISIBLE:View.GONE);
        renderCollection();
        adapter.notifyDataSetChanged();
        TextView actionItem=findViewById(R.id.shop_action_item);
        String status=selected==null?"":store.owns(selected)?getString(R.string.shop_owned):
                balance<store.price(selected)?getString(R.string.shop_shortfall,store.price(selected),store.price(selected)-balance):
                getString(R.string.shop_price,store.price(selected));
        actionItem.setText(selected==null?"":getString(R.string.shop_action_item,CharacterCatalog.itemName(selected),status));
        actionItem.setTag(selected);
        actionItem.setVisibility(selected==null?View.GONE:View.VISIBLE);
        Button buy=findViewById(R.id.shop_buy);
        if(selected==null){buy.setEnabled(false);buy.setText(R.string.shop_select_item);return;}
        boolean owned=store.owns(selected),affordable=store.balance()>=store.price(selected);
        buy.setEnabled(owned||affordable);
        buy.setText(owned?getString(R.string.shop_try_on):!affordable?getString(R.string.shop_insufficient):
                getString(R.string.shop_buy,store.price(selected)));
    }

    void renderCollection(){
        header.findViewById(R.id.collection_wishlist).setVisibility(collectionWishlistOpen?View.VISIBLE:View.GONE);
        ((Button)header.findViewById(R.id.collection_wishlist_toggle)).setText(
                collectionWishlistOpen?R.string.collection_wishlist_close:R.string.collection_wishlist_open);
        LinearLayout album=header.findViewById(R.id.collection_album);
        album.setVisibility(collectionAlbumOpen?View.VISIBLE:View.GONE);
        ((Button)header.findViewById(R.id.collection_album_toggle)).setText(
                collectionAlbumOpen?R.string.collection_album_close:R.string.collection_album_open);
        album.removeAllViews();
        String[] themes=getResources().getStringArray(R.array.shop_themes);
        for(int i=1;i<=4;i++){
            final int index=i;
            int total=0,owned=0;
            StringBuilder missing=new StringBuilder();
            for(String id:CharacterCatalog.allAccessoryIds()){
                if(ShopCatalog.themeFor(id)!=i)continue;
                total++;
                if(store.owns(id))owned++;
                else{
                    if(missing.length()>0)missing.append(", ");
                    missing.append(CharacterCatalog.itemName(id));
                }
            }
            View card=getLayoutInflater().inflate(R.layout.row_shop_collection,album,false);
            card.setTag(i);
            ((TextView)card.findViewById(R.id.collection_theme_name)).setText(themes[i]);
            ((TextView)card.findViewById(R.id.collection_progress)).setText(getString(R.string.collection_progress,owned,total));
            ((TextView)card.findViewById(R.id.collection_missing)).setText(missing.length()==0?
                    getString(R.string.collection_complete):getString(R.string.collection_missing,missing));
            card.findViewById(R.id.collection_theme_open).setOnClickListener(v->openCollectionTheme(index,false));
            card.findViewById(R.id.collection_discover).setEnabled(owned<total);
            card.findViewById(R.id.collection_discover).setOnClickListener(v->openCollectionTheme(index,true));
            album.addView(card);
        }
        boolean loaded=true;
        try{collectionTarget=collectionStore.target();}
        catch(SQLiteException|IllegalArgumentException error){loaded=false;collectionMessage(R.string.collection_read_failed);}
        Button set=header.findViewById(R.id.collection_set);
        set.setEnabled(loaded&&selected!=null&&!selected.equals(collectionTarget));
        set.setText(selected!=null&&selected.equals(collectionTarget)?R.string.collection_selected:R.string.collection_set);
        boolean hasTarget=loaded&&collectionTarget!=null;
        TextView target=header.findViewById(R.id.collection_target);
        if(!hasTarget)target.setText(loaded?R.string.collection_empty:R.string.collection_read_failed);
        else if(store.owns(collectionTarget))target.setText(getString(R.string.collection_owned,CharacterCatalog.itemName(collectionTarget)));
        else{
            int price=store.price(collectionTarget),balance=store.balance();
            target.setText(balance>=price?getString(R.string.collection_affordable,CharacterCatalog.itemName(collectionTarget),price,balance):
                    getString(R.string.collection_shortfall,CharacterCatalog.itemName(collectionTarget),price,balance,price-balance));
        }
        header.findViewById(R.id.collection_reveal).setVisibility(hasTarget?View.VISIBLE:View.GONE);
        header.findViewById(R.id.collection_clear).setVisibility(hasTarget?View.VISIBLE:View.GONE);
        Button action=header.findViewById(R.id.collection_action);
        action.setVisibility(hasTarget?View.VISIBLE:View.GONE);
        if(hasTarget){
            boolean owned=store.owns(collectionTarget),affordable=store.balance()>=store.price(collectionTarget);
            action.setEnabled(owned||affordable);
            action.setText(owned?R.string.collection_try_on:affordable?R.string.collection_buy:R.string.collection_need_coins);
        }
    }

    void renderFilters(){
        header.findViewById(R.id.shop_filters_panel).setVisibility(filtersOpen?View.VISIBLE:View.GONE);
        int count=(theme==0?0:1)+(category==0?0:1)+(ownership==0?0:1);
        ((Button)header.findViewById(R.id.shop_filters_toggle)).setText(filtersOpen?
                getString(R.string.shop_filters_close):count==0?getString(R.string.shop_filters_open):
                        getString(R.string.shop_filters_active,count));
    }

    void showHistory(){
        if(!currentAccount()){
            ((TextView)findViewById(R.id.shop_message)).setText(R.string.shop_account_changed);return;
        }
        if(historyDialog!=null&&historyDialog.isShowing())return;
        final List<CoinLedger.Entry> entries;
        try{entries=store.history();}
        catch(SQLiteException failure){
            ((TextView)findViewById(R.id.shop_message)).setText(R.string.shop_history_failed);return;
        }
        ListView history=(ListView)getLayoutInflater().inflate(R.layout.dialog_shop_history,null);
        history.setAdapter(new BaseAdapter(){
            public int getCount(){return entries.size();}
            public CoinLedger.Entry getItem(int position){return entries.get(position);}
            public long getItemId(int position){return position;}
            public boolean areAllItemsEnabled(){return false;}
            public boolean isEnabled(int position){return false;}
            public View getView(int position,View recycled,ViewGroup parent){
                View row=recycled==null?getLayoutInflater().inflate(R.layout.row_shop_history,parent,false):recycled;
                CoinLedger.Entry entry=getItem(position);row.setTag(entry.eventKey);
                ((TextView)row.findViewById(android.R.id.text1)).setText(historySource(entry));
                ((TextView)row.findViewById(android.R.id.text2)).setText(
                        "opening".equals(entry.source)?getString(R.string.shop_history_opening_balance,entry.balance):
                                getString(R.string.shop_history_change,entry.amount,entry.balance));
                ((TextView)row.findViewById(R.id.shop_history_date)).setText(entry.createdAt==null?
                        getString(R.string.shop_history_unknown_date):
                        new SimpleDateFormat("yyyy년 M월 d일 a h:mm",Locale.KOREAN).format(new Date(entry.createdAt)));
                return row;
            }
        });
        historyDialog=new AlertDialog.Builder(this).setTitle(R.string.shop_history_title)
                .setMessage(R.string.shop_history_notice).setView(history).setPositiveButton(android.R.string.ok,null).create();
        historyDialog.show();
    }

    String historySource(CoinLedger.Entry entry){
        switch(entry.source){
            case "purchase":return getString(R.string.shop_history_purchase,CharacterCatalog.itemName(entry.itemId));
            case "quest":return getString(R.string.shop_history_quest,java.time.LocalDate.parse(entry.day)
                    .format(java.time.format.DateTimeFormatter.ofPattern("M월 d일",Locale.KOREAN)));
            case "starter":return getString(R.string.shop_history_starter);
            default:return getString(R.string.shop_history_opening);
        }
    }

    void openCollectionTheme(int index,boolean missing){
        theme=index;category=0;ownership=missing?2:0;
        ((Spinner)header.findViewById(R.id.shop_theme)).setSelection(theme);
        ((Spinner)header.findViewById(R.id.shop_filter)).setSelection(ownership);
        renderCategories();refresh();
        ((ListView)findViewById(R.id.shop_list)).setSelection(1);
    }

    void revealCollectionTarget(){
        if(!currentAccount())return;
        try{collectionTarget=collectionStore.target();}
        catch(SQLiteException|IllegalArgumentException failure){collectionMessage(R.string.collection_read_failed);return;}
        if(collectionTarget==null)return;
        theme=0;category=0;ownership=0;selected=collectionTarget;
        ((Spinner)header.findViewById(R.id.shop_theme)).setSelection(0);
        ((Spinner)header.findViewById(R.id.shop_filter)).setSelection(0);
        renderCategories();refresh();
        ((ListView)findViewById(R.id.shop_list)).smoothScrollToPosition(0);
    }

    void setCollectionTarget(){
        if(selected==null||!visibleItems.contains(selected)||selected.equals(collectionTarget))return;
        changeCollectionTarget(selected);
    }

    void openCollectionQuest(){
        if(!currentAccount()){collectionMessage(R.string.collection_changed);return;}
        Intent quest=new Intent(this,AdventureActivity.class);
        if(friendId>0){
            try(Cursor friend=db.rawQuery("SELECT id FROM friends WHERE id=?",new String[]{""+friendId})){
                if(friend.moveToFirst())quest.putExtra("friend_id",friendId);
            }catch(SQLiteException error){collectionMessage(R.string.collection_quest_failed);return;}
        }
        startActivity(quest);
    }

    void changeCollectionTarget(String item){
        if(!currentAccount()){collectionMessage(R.string.collection_changed);return;}
        if(item!=null&&(!item.equals(selected)||!visibleItems.contains(item)))return;
        if(collectionDialog!=null&&collectionDialog.isShowing())return;
        final String previous;
        try{previous=collectionStore.target();}
        catch(SQLiteException|IllegalArgumentException failure){collectionMessage(R.string.collection_read_failed);return;}
        if(java.util.Objects.equals(item,previous))return;
        final ShopCollectionStore confirmedStore=collectionStore;
        final SQLiteDatabase confirmedDatabase=db;
        Runnable save=()->{
            if(!currentAccount()||confirmedDatabase!=db||confirmedStore!=collectionStore
                    ||item!=null&&(!item.equals(selected)||!visibleItems.contains(item))){
                collectionMessage(R.string.collection_changed);return;
            }
            try{
                if(!java.util.Objects.equals(previous,confirmedStore.target())){
                    collectionMessage(R.string.collection_changed);renderCollection();return;
                }
                if(item==null)confirmedStore.clear();else confirmedStore.setTarget(item);
                collectionWishlistOpen=true;
                collectionMessage(item==null?R.string.collection_cleared:R.string.collection_saved);
                renderCollection();
            }catch(SQLiteException|IllegalArgumentException failure){collectionMessage(R.string.collection_failed);}
        };
        if(previous==null){save.run();return;}
        collectionDialog=new AlertDialog.Builder(this)
                .setTitle(item==null?R.string.collection_clear_title:R.string.collection_replace_title)
                .setMessage(item==null?getString(R.string.collection_clear_message,CharacterCatalog.itemName(previous)):
                        getString(R.string.collection_replace_message,CharacterCatalog.itemName(previous),CharacterCatalog.itemName(item)))
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(item==null?R.string.collection_clear:R.string.collection_replace,(d,w)->save.run()).show();
    }

    void collectionMessage(int text){
        TextView message=header.findViewById(R.id.collection_message);
        message.setText(text);message.setVisibility(View.VISIBLE);
        ((TextView)findViewById(R.id.shop_message)).setText(text);
    }

    void confirmPurchase(){
        final String item=selected;
        if(item==null||!visibleItems.contains(item)||!currentAccount()||store.owns(item)||store.balance()<store.price(item))return;
        if(purchaseDialog!=null&&purchaseDialog.isShowing())return;
        final SQLiteDatabase confirmedDatabase=db;
        final DemoShopStore confirmedStore=store;
        final int[] confirmedBalance={store.balance()};
        purchaseDialog=new AlertDialog.Builder(this).setTitle(R.string.shop_confirm_title)
                .setMessage(confirmation(item,confirmedBalance[0]))
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(R.string.shop_confirm_buy,null).create();
        purchaseDialog.show();
        purchaseDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(!currentAccount()||db!=confirmedDatabase||store!=confirmedStore){
                purchaseDialog.setMessage(getString(R.string.shop_account_changed));return;
            }
            if(!item.equals(selected)||!visibleItems.contains(item)){purchaseDialog.dismiss();refresh();return;}
            try{
                int balance=store.balance();
                if(!store.owns(item)&&balance<store.price(item)){
                    ((TextView)findViewById(R.id.shop_message)).setText(R.string.shop_insufficient);
                    purchaseDialog.dismiss();refresh();return;
                }
                if(!store.owns(item)&&balance!=confirmedBalance[0]){
                    confirmedBalance[0]=balance;
                    purchaseDialog.setMessage(getString(R.string.shop_balance_changed)+"\n\n"+confirmation(item,balance));return;
                }
                DemoShopStore.PurchaseResult result=store.purchase(item);
                int message=result==DemoShopStore.PurchaseResult.PURCHASED?R.string.shop_purchased:
                        result==DemoShopStore.PurchaseResult.ALREADY_OWNED?R.string.shop_owned:
                        result==DemoShopStore.PurchaseResult.INSUFFICIENT_FUNDS?R.string.shop_insufficient:R.string.shop_invalid;
                ((TextView)findViewById(R.id.shop_message)).setText(message);
                if((result==DemoShopStore.PurchaseResult.PURCHASED||result==DemoShopStore.PurchaseResult.ALREADY_OWNED)
                        &&(ownership==2||ownership==3)){
                    // Keep the purchased item available for the immediate wardrobe draft action.
                    ownership=0;((Spinner)header.findViewById(R.id.shop_filter)).setSelection(0);
                }
                purchaseDialog.dismiss();refresh();
            }catch(SQLiteException error){
                purchaseDialog.setMessage(getString(R.string.shop_purchase_failed)+"\n\n"+confirmation(item,confirmedBalance[0]));
                ((TextView)findViewById(R.id.shop_message)).setText(R.string.shop_purchase_failed);
            }
        });
    }

    String confirmation(String item,int balance){
        return getString(R.string.shop_confirm,CharacterCatalog.itemName(item),store.price(item),balance,balance-store.price(item));
    }

    boolean currentAccount(){
        return db.isOpen()&&AccountSession.isEntered(this)&&openedGeneration==AccountSession.generation()
                &&openedDatabase.equals(AccountSession.databaseName(this));
    }

    void tryOn(){
        if(!currentAccount()||selected==null||!visibleItems.contains(selected)||!store.owns(selected))return;
        if(getIntent().getBooleanExtra("wardrobe_return",false)){
            setResult(RESULT_OK,new Intent().putExtra("item_id",selected).putExtra("friend_id",friendId)
                    .putExtra("shop_database",openedDatabase).putExtra("shop_generation",openedGeneration));
            finish();return;
        }
        try(Cursor friends=db.rawQuery("SELECT id FROM friends ORDER BY id DESC",null)){
            if(!friends.moveToFirst()){
                friendDialog=new AlertDialog.Builder(this).setMessage(R.string.shop_add_friend_notice)
                        .setPositiveButton(R.string.shop_add_friend,(d,w)->openMain(true))
                        .setNegativeButton(android.R.string.cancel,null).show();return;
            }
        }
        startActivity(new Intent(this,CustomizationActivity.class).putExtra("item_id",selected).putExtra("friend_id",friendId));
    }

    @Override protected void onResume(){
        super.onResume();if(adapter!=null&&currentAccount())refresh();
    }
    @Override protected void onSaveInstanceState(Bundle state){
        state.putString("selected",selected);state.putString("base",base);state.putInt("category",category);
        state.putInt("theme",theme);state.putInt("ownership",ownership);
        state.putBoolean("collection_album_open",collectionAlbumOpen);
        state.putBoolean("wishlist_open",collectionWishlistOpen);
        state.putBoolean("filters_open",filtersOpen);
        state.putBoolean("history_open",historyDialog!=null&&historyDialog.isShowing());
        state.putBoolean("purchase_open",purchaseDialog!=null&&purchaseDialog.isShowing());
        super.onSaveInstanceState(state);
    }
    @Override protected void onDestroy(){
        if(purchaseDialog!=null)purchaseDialog.dismiss();
        if(friendDialog!=null)friendDialog.dismiss();
        if(characterDialog!=null)characterDialog.dismiss();
        if(collectionDialog!=null)collectionDialog.dismiss();
        if(historyDialog!=null)historyDialog.dismiss();
        db.close();super.onDestroy();
    }
}
