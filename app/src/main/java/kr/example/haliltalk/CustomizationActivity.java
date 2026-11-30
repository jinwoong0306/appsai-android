package kr.example.haliltalk;

import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;
import kr.example.haliltalk.auth.AccountSession;
import kr.example.haliltalk.character.CharacterCatalog;
import kr.example.haliltalk.character.CharacterView;
import kr.example.haliltalk.character.SceneBackgrounds;
import kr.example.haliltalk.data.FriendsDatabase;
import kr.example.haliltalk.shop.DemoShopStore;
import kr.example.haliltalk.shop.ShopCollectionStore;

public final class CustomizationActivity extends FeatureActivity {
    private static final String[] SLOTS={"hat","face","body","back","prop"};
    SQLiteDatabase db;
    DemoShopStore store;
    private ShopCollectionStore collection;
    private Set<String> favorites=Collections.emptySet();
    private boolean favoritesOnly,favoritesLoaded,catalogOnly;
    private String catalogItem;
    private long openedGeneration;
    int friendId, slot;
    String friendName="";
    String openedDatabase, friendPackage="", scene="none", savedScene="none";
    SharedPreferences scenePreferences;
    AlertDialog discardDialog, ownershipDialog;
    String[] appearance={"chat","none","none","none","none","none"};
    String[] saved=appearance.clone();
    final ArrayList<Integer> friendIds=new ArrayList<>();
    final ArrayList<String> friendNames=new ArrayList<>();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        openedDatabase=AccountSession.databaseName(this);
        openedGeneration=AccountSession.generation();
        scenePreferences=getSharedPreferences("wardrobe_scenes_"+openedDatabase,MODE_PRIVATE);
        db=new FriendsDatabase(this).getWritableDatabase();
        store=new DemoShopStore(db);
        collection=new ShopCollectionStore(db);
        setContentView(R.layout.screen_customization);
        findViewById(R.id.wardrobe_scene).setClipToOutline(true);
        findViewById(R.id.open_settings).setOnClickListener(v->confirmDiscard(this::openSettings));
        findViewById(R.id.wardrobe_friend).setOnClickListener(v->chooseFriend());
        findViewById(R.id.wardrobe_save).setOnClickListener(v->saveAppearance());
        findViewById(R.id.wardrobe_cancel).setOnClickListener(v->{
            findViewById(R.id.wardrobe_save_error).setVisibility(View.GONE);
            appearance=saved.clone();scene=savedScene;catalogItem=null;render();
        });
        findViewById(R.id.wardrobe_favorites).setOnClickListener(v->{
            favoritesOnly=!favoritesOnly;
            if(favoritesOnly&&catalogItem!=null&&!favorites.contains(catalogItem))catalogItem=null;
            render();
            if(catalogItem!=null)revealCatalogItem(catalogItem,!store.owns(catalogItem));
        });
        findViewById(R.id.wardrobe_favorite_item).setOnClickListener(v->toggleFavorite());
        findViewById(R.id.wardrobe_buy).setOnClickListener(v->confirmPurchase());
        BottomNavigation.bind(this,R.id.nav_customize,
                destination->confirmDiscard(()->navigateFeature(destination)));
        BottomNavigation.animateTabArrival(this,getIntent());
        try(Cursor cursor=db.rawQuery("SELECT id,name FROM friends ORDER BY id DESC",null)){
            while(cursor.moveToNext()){friendIds.add(cursor.getInt(0));friendNames.add(cursor.getString(1));}
        }
        if(friendIds.isEmpty()){
            String item=state==null?getIntent().getStringExtra("item_id"):state.getString("wardrobe_catalog_item");
            catalogOnly=CharacterCatalog.slotFor(getIntent().getStringExtra("item_id"))!=null;
            if(catalogOnly){
                if(state!=null)favoritesOnly=state.getBoolean("wardrobe_favorites");
                selectCatalogItem(item==null?getIntent().getStringExtra("item_id"):item);
            }
            render();
            return;
        }
        int restored=state==null?getIntent().getIntExtra("friend_id",friendIds.get(0)):state.getInt("friend_id");
        loadFriend(friendIds.contains(restored)?restored:friendIds.get(0));
        if(state!=null&&openedDatabase.equals(state.getString("wardrobe_database"))
                &&friendPackage.equals(state.getString("wardrobe_package"))){
            String[] draft=state.getStringArray("appearance");
            if(draft!=null){
                appearance=draft;slot=state.getInt("slot");
                scene=SceneBackgrounds.normalize(state.getString("wardrobe_scene"));
                favoritesOnly=state.getBoolean("wardrobe_favorites");
                catalogItem=state.getString("wardrobe_catalog_item");
                render();
            }
        }
        if(state==null)selectCatalogItem(getIntent().getStringExtra("item_id"));
    }

    void selectCatalogItem(String item){
        if((friendId<=0&&!catalogOnly)||!currentAccount())return;
        String part=CharacterCatalog.slotFor(item);
        for(int i=0;i<SLOTS.length;i++)if(SLOTS[i].equals(part)){
            slot=i;catalogItem=item;
            boolean owned=store.owns(item);
            if(owned)appearance[i+1]=item;
            render();
            revealCatalogItem(item,!owned);
            return;
        }
    }

    private void revealCatalogItem(String item,boolean showPurchase){
        android.widget.HorizontalScrollView scroll=findViewById(R.id.wardrobe_inventory_scroll);
        scroll.post(()->{
            if(!item.equals(catalogItem))return;
            ViewGroup items=findViewById(R.id.wardrobe_items);
            View row=items.findViewWithTag(item);
            if(row!=null)scroll.requestChildRectangleOnScreen(items,
                    new android.graphics.Rect(row.getLeft(),row.getTop(),row.getRight(),row.getBottom()),true);
            View buy=findViewById(R.id.wardrobe_buy);
            if(showPurchase&&buy.isShown())buy.requestRectangleOnScreen(
                    new android.graphics.Rect(0,0,buy.getWidth(),buy.getHeight()),true);
        });
    }

    private boolean currentAccount(){
        return db.isOpen()&&AccountSession.isEntered(this)&&!AccountSession.isAuthenticating()
                &&openedGeneration==AccountSession.generation()
                &&openedDatabase.equals(AccountSession.databaseName(this));
    }

    void chooseFriend() {
        new AlertDialog.Builder(this).setTitle(R.string.customize_select)
                .setItems(friendNames.toArray(new String[0]),(dialog,index)->
                        confirmDiscard(()->loadFriend(friendIds.get(index))))
                .setNegativeButton(android.R.string.cancel,null).show();
    }

    void loadFriend(int id) {
        findViewById(R.id.wardrobe_save_error).setVisibility(View.GONE);
        catalogItem=null;
        friendId=id;friendName=friendNames.get(friendIds.indexOf(id));
        appearance=new String[]{"chat","none","none","none","none","none"};
        try(Cursor cursor=db.rawQuery("SELECT character,hat,face,body,back,prop FROM appearance WHERE friend=?",new String[]{""+id})){
            if(cursor.moveToFirst())for(int i=0;i<6;i++)appearance[i]=cursor.getString(i);
        }
        saved=appearance.clone();
        try(Cursor cursor=db.rawQuery("SELECT package FROM friends WHERE id=?",new String[]{""+id})){
            cursor.moveToFirst();friendPackage=cursor.getString(0);
        }
        scene=SceneBackgrounds.normalize(scenePreferences.getString(friendPackage,"none"));
        savedScene=scene;
        ((Button)findViewById(R.id.wardrobe_friend)).setText(friendName);
        render();
    }

    void render() {
        boolean empty=friendIds.isEmpty()&&!catalogOnly;
        findViewById(R.id.wardrobe_empty).setVisibility(empty?View.VISIBLE:View.GONE);
        for(int id:new int[]{R.id.wardrobe_content,R.id.wardrobe_actions})
            findViewById(id).setVisibility(empty?View.GONE:View.VISIBLE);
        for(int id:new int[]{R.id.wardrobe_friend,R.id.wardrobe_cancel,R.id.wardrobe_save})
            findViewById(id).setVisibility(empty||catalogOnly?View.GONE:View.VISIBLE);
        if(empty){
            TextView message=findViewById(R.id.wardrobe_empty);
            message.setText(getString(R.string.shop_friendless_body,
                    getString(R.string.shop_add_friend_notice),getString(R.string.shop_add_friend)));
            message.setOnClickListener(v->openMain(true));message.setFocusable(true);
            return;
        }
        boolean lockedPreview=catalogItem!=null&&!store.owns(catalogItem);
        String[] preview=appearance.clone();
        if(lockedPreview)preview[slot+1]=catalogItem;
        ((CharacterView)findViewById(R.id.wardrobe_preview)).setAppearance(
                preview[0],preview[1],preview[2],preview[3],preview[4],preview[5]);
        ((ImageView)findViewById(R.id.wardrobe_scene_art)).setImageResource(
                "none".equals(scene)?0:SceneBackgrounds.drawable(scene));
        ArrayList<String> worn=new ArrayList<>();
        worn.add(CharacterCatalog.nameFor(preview[0]));
        for(int i=1;i<preview.length;i++)if(!"none".equals(preview[i]))
            worn.add(CharacterCatalog.itemName(preview[i]));
        if(!"none".equals(scene))worn.add(getString(SceneBackgrounds.label(scene)));
        findViewById(R.id.wardrobe_scene).setContentDescription(getString(
                R.string.wardrobe_preview_description,android.text.TextUtils.join(", ",worn)));
        TextView previewLabel=findViewById(R.id.wardrobe_preview_only);
        previewLabel.setVisibility(lockedPreview?View.VISIBLE:View.GONE);
        if(lockedPreview)previewLabel.setText(getString(R.string.wardrobe_locked_preview,CharacterCatalog.itemName(catalogItem)));
        LinearLayout bases=findViewById(R.id.wardrobe_characters);
        for(int i=0;i<CharacterCatalog.CHARACTER_IDS.length;i++){
            String id=CharacterCatalog.CHARACTER_IDS[i];
            addChoice(bases,id,CharacterCatalog.CHARACTER_NAMES[i],0);
        }
        LinearLayout tabs=findViewById(R.id.wardrobe_tabs);
        String[] names=getResources().getStringArray(R.array.accessory_slot_names);
        for(int i=0;i<names.length;i++){
            int index=i;
            if(tabs.getChildCount()<=i){
                Button tab=new Button(this,null,0,R.style.WardrobeReferenceTab);
                LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,-2);
                p.setMarginEnd(dp(8));tabs.addView(tab,p);
                tab.setOnClickListener(v->{if(slot!=index){slot=index;catalogItem=null;render();}});
            }
            Button tab=(Button)tabs.getChildAt(i);
            tab.setText(names[i]);tab.setSelected(slot==i);
            tab.setTextColor(getColor(slot==i?R.color.on_primary:R.color.reference_purple_ink));
            tab.setContentDescription(slot==i?getString(R.string.selected_choice_format,names[i]):names[i]);
        }
        String[][] ids={CharacterCatalog.HAT_IDS,CharacterCatalog.FACE_IDS,CharacterCatalog.BODY_IDS,CharacterCatalog.BACK_IDS,CharacterCatalog.PROP_IDS};
        String[][] labels={CharacterCatalog.HAT_NAMES,CharacterCatalog.FACE_NAMES,CharacterCatalog.BODY_NAMES,CharacterCatalog.BACK_NAMES,CharacterCatalog.PROP_NAMES};
        AccessoryGrid items=findViewById(R.id.wardrobe_items);
        String inventoryKey=slot+":"+favoritesOnly;
        if(!inventoryKey.equals(items.getTag())){
            items.removeAllViews();items.setTag(inventoryKey);
            findViewById(R.id.wardrobe_inventory_scroll).post(()->
                    ((android.widget.HorizontalScrollView)findViewById(R.id.wardrobe_inventory_scroll)).scrollTo(0,0));
        }
        int shown=0;
        for(int i=0;i<ids[slot].length;i++){
            String id=ids[slot][i];
            View row=items.findViewWithTag(id);
            if(!favoritesOnly||favoritesLoaded&&favorites.contains(id)){
                addChoice(items,id,labels[slot][i],slot+1);
                items.findViewWithTag(id).setVisibility(View.VISIBLE);
                shown++;
            }else if(row!=null)items.removeView(row);
        }
        ((TextView)findViewById(R.id.wardrobe_inventory_title)).setText(
                getString(R.string.wardrobe_reference_inventory,names[slot]));
        renderCatalog(shown);
        renderScenes();
        findViewById(R.id.wardrobe_save).setEnabled(hasChanges());
        findViewById(R.id.wardrobe_cancel).setEnabled(hasChanges());
        ReferenceActions.label(findViewById(R.id.wardrobe_save),
                hasChanges()?R.string.wardrobe_reference_save:R.string.wardrobe_reference_saved,
                R.drawable.ic_reference_save);
    }

    void addChoice(ViewGroup parent,String id,String label,int part) {
        View row=parent.findViewWithTag(id);
        if(row==null){
            row=getLayoutInflater().inflate(R.layout.row_wardrobe_choice,parent,false);parent.addView(row);
            if(part>0){
                row.findViewById(R.id.choice_character).setVisibility(View.GONE);
                ImageView image=row.findViewById(R.id.wardrobe_item_image);image.setVisibility(View.VISIBLE);
                if("none".equals(id))image.setImageResource(R.drawable.wardrobe_none);
                else loadAccessoryIcon(image,label,part);
            }
        }
        row.setTag(id);boolean selected=id.equals(appearance[part]);
        row.setSelected(selected||part>0&&id.equals(catalogItem));
        if(part==0){
            String[] preview=appearance.clone();preview[part]=id;
            ((CharacterView)row.findViewById(R.id.choice_character)).setAppearance(
                    preview[0],preview[1],preview[2],preview[3],preview[4],preview[5]);
        }
        boolean owned=part==0||store.owns(id);
        ((TextView)row.findViewById(R.id.choice_label)).setText(label);
        TextView price=row.findViewById(R.id.wardrobe_item_price);
        price.setVisibility(owned?View.GONE:View.VISIBLE);
        if(!owned)price.setText(getString(R.string.shop_price,store.price(id)));
        row.findViewById(R.id.choice_lock).setVisibility(owned?View.GONE:View.VISIBLE);
        row.findViewById(R.id.choice_check).setVisibility(selected?View.VISIBLE:View.INVISIBLE);
        String description=owned?label:getString(R.string.shop_locked,label,store.price(id));
        row.setContentDescription(selected?getString(R.string.selected_choice_format,description):description);
        row.setOnClickListener(v->{
            if(part==0||"none".equals(id)){appearance[part]=id;catalogItem=null;render();}
            else selectCatalogItem(id);
        });
    }

    private void renderCatalog(int shown){
        int balance=store.balance();
        ((TextView)findViewById(R.id.wardrobe_balance)).setText(getString(R.string.shop_balance,balance));
        ImageButton filter=findViewById(R.id.wardrobe_favorites);
        bindHeart(filter,favoritesOnly,favoritesOnly?R.string.shop_show_all:R.string.shop_show_favorites);
        filter.setEnabled(favoritesLoaded);
        TextView empty=findViewById(R.id.wardrobe_catalog_empty);
        empty.setText(favoritesLoaded?R.string.shop_favorites_empty:R.string.shop_favorites_read_failed);
        empty.setVisibility(shown==0?View.VISIBLE:View.GONE);
        boolean selected=catalogItem!=null&&(!favoritesOnly||favorites.contains(catalogItem));
        findViewById(R.id.wardrobe_catalog_item_actions).setVisibility(selected?View.VISIBLE:View.GONE);
        if(!selected)return;
        ImageButton heart=findViewById(R.id.wardrobe_favorite_item);
        boolean favorite=favorites.contains(catalogItem);
        String label=CharacterCatalog.itemName(catalogItem);
        bindHeart(heart,favorite,favorite?R.string.shop_unfavorite_item:R.string.shop_favorite_item,label);
        heart.setEnabled(favoritesLoaded&&currentAccount());
        boolean owned=store.owns(catalogItem);
        Button buy=findViewById(R.id.wardrobe_buy);
        buy.setVisibility(owned?View.GONE:View.VISIBLE);
        buy.setEnabled(currentAccount()&&balance>=store.price(catalogItem));
        buy.setText(balance>=store.price(catalogItem)?getString(R.string.shop_buy,store.price(catalogItem)):
                getString(R.string.shop_insufficient));
        ((TextView)findViewById(R.id.wardrobe_catalog_name)).setText(label);
    }

    private void bindHeart(ImageButton button,boolean active,int description,Object... args){
        button.setImageResource(active?R.drawable.ic_heart_filled:R.drawable.ic_heart);
        button.setSelected(active);
        button.setContentDescription(getString(description,args));
    }

    private void refreshFavorites(){
        try{
            favorites=collection.favorites();favoritesLoaded=true;
        }catch(SQLiteException|IllegalArgumentException error){
            favoritesLoaded=false;
            showError(R.string.shop_favorites_read_failed);
        }
    }

    private void toggleFavorite(){
        if(!currentAccount()||!favoritesLoaded||catalogItem==null)return;
        try{
            boolean favorite=!favorites.contains(catalogItem);
            collection.setFavorite(catalogItem,favorite);
            if(!favorite&&favoritesOnly)catalogItem=null;
            refreshFavorites();render();
        }catch(SQLiteException error){showError(R.string.shop_favorite_failed);}
    }

    private void confirmPurchase(){
        String item=catalogItem;
        if(item==null||!currentAccount()||store.owns(item)||store.balance()<store.price(item))return;
        if(ownershipDialog!=null&&ownershipDialog.isShowing())return;
        int targetFriend=friendId;
        DemoShopStore confirmedStore=store;
        int[] balance={store.balance()};
        ownershipDialog=new AlertDialog.Builder(this).setTitle(R.string.shop_confirm_title)
                .setMessage(purchaseSummary(item,balance[0]))
                .setNegativeButton(android.R.string.cancel,null)
                .setPositiveButton(R.string.shop_confirm_buy,null).create();
        ReferenceActions.dismissOnEscape(ownershipDialog);
        ownershipDialog.show();
        ownershipDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(!currentAccount()||targetFriend!=friendId||confirmedStore!=store||!item.equals(catalogItem)){
                ownershipDialog.setMessage(getString(R.string.shop_account_changed));return;
            }
            try{
                int current=store.balance();
                if(!store.owns(item)&&current<store.price(item)){
                    ownershipDialog.dismiss();showError(R.string.shop_insufficient);render();return;
                }
                if(!store.owns(item)&&current!=balance[0]){
                    balance[0]=current;
                    ownershipDialog.setMessage(getString(R.string.shop_balance_changed)+"\n\n"+purchaseSummary(item,current));
                    return;
                }
                switch(store.purchase(item)){
                    case PURCHASED:
                    case ALREADY_OWNED:
                        findViewById(R.id.wardrobe_save_error).setVisibility(View.GONE);
                        selectCatalogItem(item);
                        findViewById(R.id.wardrobe_buy).announceForAccessibility(getString(R.string.shop_purchased));
                        break;
                    case INSUFFICIENT_FUNDS: showError(R.string.shop_insufficient);render();break;
                    case INVALID_ITEM: showError(R.string.shop_invalid);break;
                }
                ownershipDialog.dismiss();
            }catch(SQLiteException error){
                ownershipDialog.setMessage(getString(R.string.shop_purchase_failed)+"\n\n"+purchaseSummary(item,balance[0]));
            }
        });
    }

    private String purchaseSummary(String item,int balance){
        return getString(R.string.shop_confirm,CharacterCatalog.itemName(item),store.price(item),balance,balance-store.price(item));
    }

    private void showError(int message){
        TextView error=findViewById(R.id.wardrobe_save_error);
        error.setText(message);error.setVisibility(View.VISIBLE);
    }

    void loadAccessoryIcon(ImageView image,String label,int part) {
        String[] folders={"머리","얼굴","목과몸","등","손소품"};
        String folder="characters/accessories/"+folders[part-1];
        try{
            for(String file:getAssets().list(folder)){
                if(!file.endsWith("_"+label+".png"))continue;
                try(InputStream stream=getAssets().open(folder+"/"+file)){
                    BitmapFactory.Options options=new BitmapFactory.Options();options.inScaled=false;
                    Bitmap bitmap=BitmapFactory.decodeStream(stream,null,options);
                    bitmap.setDensity(Bitmap.DENSITY_NONE);
                    BitmapDrawable drawable=new BitmapDrawable(getResources(),bitmap);
                    drawable.setFilterBitmap(false);image.setImageDrawable(drawable);return;
                }
            }
            throw new IllegalStateException("Missing wardrobe icon: "+label);
        }catch(IOException error){throw new IllegalStateException("Cannot open wardrobe icon: "+label,error);}
    }

    void renderScenes() {
        ViewGroup backgrounds=findViewById(R.id.wardrobe_backgrounds);
        for(String id:SceneBackgrounds.IDS){
            View row=backgrounds.findViewWithTag(id);
            if(row==null){
                row=getLayoutInflater().inflate(R.layout.row_wardrobe_scene,backgrounds,false);
                row.setTag(id);backgrounds.addView(row);
                ImageView image=row.findViewById(R.id.wardrobe_scene_image);
                image.setImageResource("none".equals(id)?R.drawable.wardrobe_none:SceneBackgrounds.drawable(id));
                if("none".equals(id))image.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
                ((TextView)row.findViewById(R.id.choice_label)).setText(SceneBackgrounds.label(id));
                row.setOnClickListener(v->{scene=id;catalogItem=null;render();});
            }
            boolean selected=id.equals(scene);row.setSelected(selected);
            row.findViewById(R.id.choice_check).setVisibility(selected?View.VISIBLE:View.INVISIBLE);
            String label=getString(SceneBackgrounds.label(id));
            row.setContentDescription(selected?getString(R.string.selected_choice_format,label):label);
        }
    }

    boolean hasChanges() { return friendId>0&&(!Arrays.equals(saved,appearance)||!savedScene.equals(scene)); }

    void saveAppearance() {
        if(!currentAccount()){finish();return;}
        if(friendId<=0)return;
        TextView error=findViewById(R.id.wardrobe_save_error);
        error.setVisibility(View.GONE);
        for(int i=1;i<appearance.length;i++)if(!store.owns(appearance[i])){
            error.setText(R.string.shop_ownership_needed);error.setVisibility(View.VISIBLE);return;
        }
        ContentValues values=new ContentValues();values.put("friend",friendId);
        String[] columns={"character","hat","face","body","back","prop"};
        for(int i=0;i<columns.length;i++)values.put(columns[i],appearance[i]);
        if(db.insertWithOnConflict("appearance",null,values,SQLiteDatabase.CONFLICT_REPLACE)==-1){
            error.setText(R.string.wardrobe_reference_save_failed);error.setVisibility(View.VISIBLE);return;
        }
        scenePreferences.edit().putString(friendPackage,scene).apply();
        saved=appearance.clone();savedScene=scene;catalogItem=null;render();
        findViewById(R.id.wardrobe_save).announceForAccessibility(getString(R.string.customize_saved));
    }

    void confirmDiscard(Runnable action) {
        if(!hasChanges()){action.run();return;}
        if(discardDialog!=null&&discardDialog.isShowing())return;
        discardDialog=new AlertDialog.Builder(this).setTitle(R.string.wardrobe_reference_discard_title)
                .setMessage(R.string.customize_unsaved)
                .setPositiveButton(R.string.customize_discard,(d,w)->{
                    appearance=saved.clone();scene=savedScene;render();action.run();
                })
                .setNegativeButton(R.string.customize_keep,null).create();
        ReferenceActions.dismissOnEscape(discardDialog);
        discardDialog.show();
        discardDialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(getColor(R.color.reference_danger));
        discardDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setFocusableInTouchMode(true);
        discardDialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();
    }

    int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    @Override protected void onSaveInstanceState(Bundle state){
        state.putInt("friend_id",friendId);state.putStringArray("appearance",appearance);state.putInt("slot",slot);
        state.putString("wardrobe_database",openedDatabase);state.putString("wardrobe_package",friendPackage);
        state.putString("wardrobe_scene",scene);
        state.putBoolean("wardrobe_favorites",favoritesOnly);
        state.putString("wardrobe_catalog_item",catalogItem);
        super.onSaveInstanceState(state);
    }
    @Override public void onBackPressed(){confirmDiscard(this::finish);}
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)ReferenceActions.systemBars(this);
    }
    @Override protected void onResume(){
        super.onResume();
        if((friendId>0||catalogOnly)&&currentAccount()){refreshFavorites();render();}
    }
    @Override protected void onDestroy(){
        if(discardDialog!=null)discardDialog.dismiss();
        if(ownershipDialog!=null)ownershipDialog.dismiss();
        if(db!=null)db.close();super.onDestroy();
    }
}
