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
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import kr.example.haliltalk.character.CharacterCatalog;
import kr.example.haliltalk.auth.AccountSession;
import kr.example.haliltalk.character.CharacterView;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.shop.DemoShopStore;
import kr.example.haliltalk.shop.ShopCollectionStore;

public final class ShopActivity extends FeatureActivity {
    SQLiteDatabase db;
    DemoShopStore store;
    ShopCollectionStore collectionStore;
    Set<String> favorites=new HashSet<>();
    boolean favoritesOnly,favoritesLoaded;
    String selected="crown";
    int category,friendId;
    String openedDatabase;
    long openedGeneration;
    View header;
    final ArrayList<String> visibleItems=new ArrayList<>();
    BaseAdapter adapter;
    AlertDialog purchaseDialog,friendDialog;
    final String[] slots={"","hat","face","body","back","prop"};

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        openedDatabase=AccountSession.databaseName(this);openedGeneration=AccountSession.generation();
        db=new FriendsDatabase(this).getWritableDatabase();store=new DemoShopStore(db);
        collectionStore=new ShopCollectionStore(db);
        friendId=getIntent().getIntExtra("friend_id",0);
        if(state!=null){
            selected=state.getString("selected");
            category=state.getInt("category");favoritesOnly=state.getBoolean("favorites_only");
        }
        else if(CharacterCatalog.slotFor(getIntent().getStringExtra("item_id"))!=null)
            selected=getIntent().getStringExtra("item_id");
        setContentView(R.layout.screen_shop);
        findViewById(R.id.open_settings).setOnClickListener(v->openSettings());
        findViewById(R.id.shop_help).setOnClickListener(v->HelpGuide.show(this,"shop"));
        findViewById(R.id.shop_back).setOnClickListener(v->finish());
        findViewById(R.id.shop_favorites_toggle).setOnClickListener(v->{
            favoritesOnly=!favoritesOnly;refresh();
        });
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
        findViewById(R.id.shop_buy).setOnClickListener(v->{
            if(selected!=null&&visibleItems.contains(selected)&&store.owns(selected))tryOn();
            else confirmPurchase();
        });
        list.addHeaderView(header,null,false);
        list.setItemsCanFocus(true);
        adapter=new BaseAdapter(){
            public int getCount(){return visibleItems.size();}
            public String getItem(int position){return visibleItems.get(position);}
            public long getItemId(int position){return position;}
            public View getView(int position,View recycled,ViewGroup parent){
                View row=recycled==null?getLayoutInflater().inflate(R.layout.row_shop,parent,false):recycled;
                String id=getItem(position);row.setTag(id);
                row.setBackgroundResource(id.equals(selected)?R.drawable.bg_selected_card:R.drawable.bg_card);
                row.setOnClickListener(v->{selected=id;refresh();});
                preview(row.findViewById(R.id.shop_row_character),id);
                ((TextView)row.findViewById(R.id.shop_row_name)).setText(CharacterCatalog.itemName(id));
                ((TextView)row.findViewById(R.id.shop_row_price)).setText(store.owns(id)?
                        getString(R.string.shop_owned):getString(R.string.shop_price,store.price(id)));
                row.findViewById(R.id.shop_row_check).setVisibility(id.equals(selected)?View.VISIBLE:View.INVISIBLE);
                ImageButton heart=row.findViewById(R.id.shop_row_favorite);
                boolean favorite=favorites.contains(id);
                heart.setImageResource(favorite?R.drawable.ic_heart_filled:R.drawable.ic_heart);
                heart.setSelected(favorite);heart.setEnabled(favoritesLoaded&&currentAccount());
                heart.setContentDescription(getString(favorite?R.string.shop_unfavorite_item:R.string.shop_favorite_item,
                        CharacterCatalog.itemName(id)));
                heart.setOnClickListener(v->toggleFavorite(id));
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
    }

    void preview(CharacterView view,String item){
        String slot=CharacterCatalog.slotFor(item);
        view.setAppearance("chat","hat".equals(slot)?item:"none","face".equals(slot)?item:"none",
                "body".equals(slot)?item:"none","back".equals(slot)?item:"none","prop".equals(slot)?item:"none");
    }

    void renderCategories(){
        LinearLayout tabs=header.findViewById(R.id.shop_categories);tabs.removeAllViews();
        String[] names=getResources().getStringArray(R.array.shop_categories);
        for(int i=0;i<names.length;i++){
            int index=i;Button tab=new Button(this,null,0,R.style.SecondaryButton);
            tab.setTag(slots[i]);tab.setText(names[i]);
            tab.setSelected(category==i);tab.setTextColor(getColor(category==i?R.color.on_primary:R.color.ink));
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-2,-2);
            params.setMarginEnd(Math.round(8*getResources().getDisplayMetrics().density));tabs.addView(tab,params);
            tab.setOnClickListener(v->{category=index;renderCategories();refresh();});
        }
    }

    void refresh(){
        TextView message=findViewById(R.id.shop_message);
        try{
            favorites=collectionStore.favorites();favoritesLoaded=true;
            if(getString(R.string.shop_favorites_read_failed).contentEquals(message.getText()))message.setText("");
        }
        catch(SQLiteException|IllegalArgumentException error){
            favoritesLoaded=false;
            message.setText(R.string.shop_favorites_read_failed);
        }
        int balance=store.balance();
        visibleItems.clear();
        for(String id:CharacterCatalog.allAccessoryIds()){
            if((category==0||slots[category].equals(CharacterCatalog.slotFor(id)))
                    &&(!favoritesOnly||favoritesLoaded&&favorites.contains(id)))visibleItems.add(id);
        }
        // A heart or category change never replaces the user's pending selection.
        boolean selectionVisible=selected!=null&&visibleItems.contains(selected);
        ImageButton toggle=findViewById(R.id.shop_favorites_toggle);
        toggle.setImageResource(favoritesOnly?R.drawable.ic_heart_filled:R.drawable.ic_heart);
        toggle.setSelected(favoritesOnly);
        toggle.setContentDescription(getString(favoritesOnly?R.string.shop_show_all:R.string.shop_show_favorites));
        ((TextView)header.findViewById(R.id.shop_balance)).setText(getString(R.string.shop_balance,balance));
        ((TextView)header.findViewById(R.id.shop_results)).setText(getString(R.string.shop_results,visibleItems.size()));
        TextView empty=header.findViewById(R.id.shop_empty);
        empty.setText(favoritesOnly&&!favoritesLoaded?R.string.shop_favorites_read_failed:
                favoritesOnly?R.string.shop_favorites_empty:R.string.shop_empty);
        empty.setVisibility(visibleItems.isEmpty()?View.VISIBLE:View.GONE);
        adapter.notifyDataSetChanged();
        TextView actionItem=findViewById(R.id.shop_action_item);
        String status=!selectionVisible?"":store.owns(selected)?getString(R.string.shop_owned):
                balance<store.price(selected)?getString(R.string.shop_shortfall,store.price(selected),store.price(selected)-balance):
                getString(R.string.shop_price,store.price(selected));
        actionItem.setText(selectionVisible?getString(R.string.shop_action_item,CharacterCatalog.itemName(selected),status):"");
        actionItem.setTag(selectionVisible?selected:null);
        actionItem.setVisibility(selectionVisible?View.VISIBLE:View.GONE);
        Button buy=findViewById(R.id.shop_buy);
        if(!selectionVisible){buy.setEnabled(false);buy.setText(R.string.shop_select_item);return;}
        boolean owned=store.owns(selected),affordable=balance>=store.price(selected);
        buy.setEnabled(currentAccount()&&(owned||affordable));
        buy.setText(owned?getString(R.string.shop_try_on):!affordable?getString(R.string.shop_insufficient):
                getString(R.string.shop_buy,store.price(selected)));
    }

    void toggleFavorite(String item){
        if(!currentAccount()){
            ((TextView)findViewById(R.id.shop_message)).setText(R.string.shop_account_changed);return;
        }
        if(!favoritesLoaded||!visibleItems.contains(item))return;
        boolean favorite=!favorites.contains(item);
        try{
            collectionStore.setFavorite(item,favorite);
            ((TextView)findViewById(R.id.shop_message)).setText(
                    favorite?R.string.shop_favorite_added:R.string.shop_favorite_removed);
            refresh();
        }catch(SQLiteException error){
            ((TextView)findViewById(R.id.shop_message)).setText(R.string.shop_favorite_failed);
        }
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
        state.putString("selected",selected);state.putInt("category",category);
        state.putBoolean("favorites_only",favoritesOnly);
        state.putBoolean("purchase_open",purchaseDialog!=null&&purchaseDialog.isShowing());
        super.onSaveInstanceState(state);
    }
    @Override protected void onDestroy(){
        if(purchaseDialog!=null)purchaseDialog.dismiss();
        if(friendDialog!=null)friendDialog.dismiss();
        db.close();super.onDestroy();
    }
}
