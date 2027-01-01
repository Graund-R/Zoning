package garden.zoning.local;

import android.app.*;
import android.os.Bundle;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.*;
import static garden.zoning.local.InventoryModel.*;

public final class InventoryActivity extends Activity {
    final InventoryModel model=new InventoryModel();
    final ArrayList<String> undo=new ArrayList<>(), redo=new ArrayList<>();
    final ArrayList<Board> boards=new ArrayList<>();
    final Map<String,Integer> offsets=new HashMap<>();
    final int ink=0xff193e34, accent=0xff247052, paper=0xfff7f8f2, muted=0xff526b60, line=0xffcad7cf;
    FrameLayout root;
    LinearLayout page, list;
    ScrollView scroll;
    Button backStep,forwardStep,selection;
    SharedPreferences store;
    String selected="";
    Board source;
    Entry dragged;
    Ghost ghost;
    float pointerX,pointerY;
    int grabX,grabY;
    interface Change { void run() throws JSONException; }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(ink);
        store=getSharedPreferences("inventory.v1",MODE_PRIVATE);
        try {
            model.restore(store.getString("state","[]"));
            loadHistory("undo",undo); loadHistory("redo",redo);
        }
        catch(Exception e){ new AlertDialog.Builder(this).setMessage("Не удалось открыть сохранённые инвентари.").setPositiveButton("Назад",(d,w)->finish()).setCancelable(false).show(); return; }
        root=new FrameLayout(this); setContentView(root);
        page=column(); root.addView(page); page.setBackgroundColor(paper);
        LinearLayout head=row(); head.setBackgroundColor(ink); page.addView(head);
        button(head,"‹",()->finish()).setContentDescription("Вернуться к зонам");
        TextView title=label("Инвентари",20); title.setTextColor(-1); grow(head,title);
        backStep=button(head,"↶",()->history(false)); backStep.setContentDescription("Отменить");
        forwardStep=button(head,"↷",()->history(true)); forwardStep.setContentDescription("Повторить");
        LinearLayout bar=row(); page.addView(bar);
        button(bar,"＋ Инвентарь",()->edit(null,true,""));
        button(bar,"＋ Предмет",()->edit(null,false,""));
        scroll=new ScrollView(this); scroll.setFillViewport(true); page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        list=column(); list.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS); list.setPadding(dp(10),0,dp(10),dp(12)); scroll.addView(list);
        selection=new Button(this); selection.setAllCaps(false); selection.setSingleLine(); page.addView(selection);
        selection.setOnClickListener(v->{Entry e=model.find(selected); if(e!=null) itemMenu(e);});
        render();
    }
    int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    LinearLayout column(){LinearLayout v=new LinearLayout(this); v.setOrientation(1); return v;}
    LinearLayout row(){LinearLayout v=new LinearLayout(this); v.setGravity(Gravity.CENTER_VERTICAL); return v;}
    TextView label(String s,int size){TextView v=new TextView(this); v.setText(s); v.setTextColor(ink); v.setTextSize(size); v.setPadding(dp(6),dp(5),dp(6),dp(5)); return v;}
    Button button(LinearLayout host,String text,Runnable action){
        Button b=new Button(this); b.setText(text); b.setAllCaps(false); b.setTextSize(15); b.setTextColor(ink);
        b.setMinWidth(0); b.setMinimumWidth(0); b.setPadding(dp(9),0,dp(9),0);
        b.setBackgroundTintList(ColorStateList.valueOf(0xffe4eee5)); host.addView(b);
        b.setOnClickListener(v->action.run()); return b;
    }
    void grow(LinearLayout row,View v){row.addView(v,new LinearLayout.LayoutParams(0,-2,1));}
    void toast(String text){Toast.makeText(this,text,Toast.LENGTH_SHORT).show();}
    void remember(ArrayList<String> stack,String state){stack.add(state); if(stack.size()>10) stack.remove(0);}
    void loadHistory(String key,List<String> stack) throws JSONException {
        JSONArray saved=new JSONArray(store.getString(key,"[]"));
        for(int i=Math.max(0,saved.length()-10);i<saved.length();i++)stack.add(saved.getString(i));
    }
    void persist(List<String> past,List<String> future) throws JSONException {
        boolean saved=store.edit().putString("state",model.snapshot())
            .putString("undo",new JSONArray(past).toString())
            .putString("redo",new JSONArray(future).toString()).commit();
        if(!saved)throw new JSONException("storage");
        if(!new ZoningBackups(this).daily())toast("Не удалось создать внутреннюю автокопию");
        ZoningExternalBackups.get(this).changed();
        undo.clear();undo.addAll(past);redo.clear();redo.addAll(future);
    }
    void change(Change action){
        String before=null;
        try {
            before=model.snapshot(); action.run();
            if(!before.equals(model.snapshot())){
                ArrayList<String> past=new ArrayList<>(undo);remember(past,before);
                persist(past,Collections.emptyList());
            }
        } catch(Exception e){
            if(before!=null) try {model.restore(before);} catch(JSONException ignored){}
            toast("Изменение не сохранено");
        }
        render();
    }
    void history(boolean forward){
        ArrayList<String> past=new ArrayList<>(undo), future=new ArrayList<>(redo);
        ArrayList<String> from=forward?future:past, to=forward?past:future;
        if(from.isEmpty()) return;
        String before=null;
        try {
            before=model.snapshot(); model.restore(from.remove(from.size()-1));
            remember(to,before);persist(past,future);
        } catch(Exception e){
            if(before!=null) try{model.restore(before);}catch(JSONException ignored){}
            toast("Не удалось сохранить действие");
        }
        render();
    }
    void status(){
        Entry e=model.find(selected);
        selection.setEnabled(e!=null); selection.setText(e==null?"Выберите предмет":e.icon+"  "+e.name+"   ·   Действия  ⋯");
        backStep.setEnabled(!undo.isEmpty()); forwardStep.setEnabled(!redo.isEmpty());
        for(Board b:boards)b.invalidate();
    }
    void render(){
        for(Board b:boards) if(b.grid!=null) offsets.put(b.grid.id,((View)b.getParent()).getScrollX());
        boards.clear(); list.removeAllViews();
        for(Entry g:model.children("",true)) section(list,g,0);
        TextView heading=label("Без места",19); list.addView(heading);
        List<Entry> loose=model.children("",false);
        if(loose.isEmpty()) list.addView(label("Здесь появятся новые и извлечённые предметы",14));
        for(Entry e:loose){
            LinearLayout card=row(); list.addView(card);
            Board tile=new Board(null,e); int cell=Math.max(1,Math.min(dp(26),dp(62)/Math.max(e.shape.w,e.shape.h)));
            tile.cell=cell; boards.add(tile); card.addView(tile,new LinearLayout.LayoutParams(0,Math.max(dp(48),e.shape.h*cell),1));
            tile.setContentDescription(e.name);
            button(card,"⋯",()->itemMenu(e));
            nested(list,e,0);
        }
        status();
    }
    void nested(LinearLayout host,Entry e,int depth){
        if(!e.open)return;
        List<Entry> pockets=model.children(e.id,true);
        if(!pockets.isEmpty()) host.addView(label(e.icon+"  "+e.name+"  /  отделения",14));
        for(Entry g:pockets)section(host,g,depth+1);
    }
    void section(LinearLayout host,Entry g,int depth){
        LinearLayout box=column(); GradientDrawable bg=new GradientDrawable(); bg.setColor(-1); bg.setCornerRadius(dp(10)); bg.setStroke(dp(1),line); box.setBackground(bg);
        box.setPadding(dp(6),dp(3),dp(6),dp(6)); LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.setMargins(dp(4*Math.min(depth,4)),dp(7),0,0); host.addView(box,lp);
        LinearLayout head=row(); box.addView(head);
        TextView title=label((g.open?"▾  ":"▸  ")+g.icon+"  "+g.name,18); grow(head,title);
        title.setOnClickListener(v->change(()->g.open=!g.open)); head.addView(label(g.shape.w+"×"+g.shape.h,13));
        button(head,"⋯",()->gridMenu(g));
        if(!g.open)return;
        Board board=new Board(g,null); boards.add(board);
        int available=getResources().getDisplayMetrics().widthPixels-dp(44+4*Math.min(depth,4));
        board.cell=Math.max(dp(23),Math.min(dp(46),available/g.shape.w));
        addScrollable(box,board,g.shape);
        Integer offset=offsets.get(g.id);
        if(offset!=null && offset>0){View strip=(View)board.getParent();strip.post(()->strip.scrollTo(offset,0));}
        for(Entry child:model.children(g.id,false))nested(host,child,depth);
    }
    void addScrollable(LinearLayout box,Board board,Shape s){
        HorizontalScrollView strip=new HorizontalScrollView(this); strip.setFillViewport(false);
        box.addView(strip); strip.addView(board,new FrameLayout.LayoutParams(s.w*board.cell,s.h*board.cell));
    }
    void select(Entry e){selected=e.id;status();}
    void menu(String title,List<String> labels,List<Runnable> actions){
        new AlertDialog.Builder(this).setTitle(title).setItems(labels.toArray(new String[0]),(d,i)->actions.get(i).run()).show();
    }
    void option(List<String> names,List<Runnable> jobs,String name,Runnable job){names.add(name);jobs.add(job);}
    void gridMenu(Entry g){
        List<String> n=new ArrayList<>(); List<Runnable> a=new ArrayList<>();
        option(n,a,"Редактировать",()->edit(g,true,g.parent));
        List<Entry> siblings=model.children(g.parent,true); int index=siblings.indexOf(g);
        if(index>0)option(n,a,"Выше",()->swap(g,siblings.get(index-1)));
        if(index+1<siblings.size())option(n,a,"Ниже",()->swap(g,siblings.get(index+1)));
        option(n,a,"Удалить инвентарь",()->confirmRemove(g)); menu(g.name,n,a);
    }
    void swap(Entry a,Entry b){change(()->Collections.swap(model.entries,model.entries.indexOf(a),model.entries.indexOf(b)));}
    void itemMenu(Entry e){
        select(e);
        List<String> n=new ArrayList<>(); List<Runnable> a=new ArrayList<>();
        option(n,a,"Редактировать",()->edit(e,false,e.parent));
        option(n,a,"Повернуть на 90°",()->{
            Shape rotated=e.shape.rotate();
            if(!e.parent.isEmpty()&&!model.fits(e,rotated,model.find(e.parent),e.x,e.y)){toast("Для поворота недостаточно места");return;}
            change(()->e.shape=rotated);
        });
        if(!model.children(e.id,true).isEmpty())option(n,a,e.open?"Закрыть отделения":"Открыть отделения",()->change(()->e.open=!e.open));
        option(n,a,"Добавить отделение",()->edit(null,true,e.id));
        option(n,a,"Копировать с содержимым",()->change(()->{Entry c=model.copy(e,""); model.loose(c); selected=c.id;}));
        if(!e.parent.isEmpty())option(n,a,"Извлечь в «Без места»",()->change(()->model.loose(e)));
        option(n,a,"Удалить предмет",()->confirmRemove(e)); menu(e.name,n,a);
    }
    void confirmRemove(Entry e){
        new AlertDialog.Builder(this).setTitle("Удалить «"+e.name+"»?").setMessage("Содержимое перейдёт в «Без места».")
            .setNegativeButton("Отмена",null).setPositiveButton("Удалить",(d,w)->change(()->model.delete(e))).show();
    }
    EditText field(LinearLayout box,String label,String text){
        box.addView(label(label,14)); EditText edit=new EditText(this); edit.setSingleLine(); edit.setText(text); box.addView(edit); return edit;
    }
    void edit(Entry existing,boolean grid,String parent){
        final Entry draft;
        try {draft=existing==null?new Entry(grid,"",grid?"▦":"◆",grid?0xff638977:0xff5088ac,new Shape(grid?5:1,grid?4:1)):new Entry(existing.json(),false);}
        catch(JSONException e){toast("Не удалось открыть редактор");return;}
        ScrollView scroller=new ScrollView(this); LinearLayout form=column(); form.setPadding(dp(16),dp(6),dp(16),dp(12)); scroller.addView(form);
        EditText name=field(form,"Название",draft.name),icon=field(form,"Иконка",draft.icon);
        EditText desc=grid?null:field(form,"Описание (необязательно)",draft.description);
        EditText color=field(form,"Цвет · #RRGGBB",String.format(Locale.ROOT,"#%06X",draft.color&0xffffff));
        LinearLayout swatches=row(); form.addView(swatches);
        for(int rgb:new int[]{0xff638977,0xff5088ac,0xff965e79,0xffac763d,0xff67679f,0xff95764e}){
            Button b=button(swatches,"",()->{draft.color=rgb; color.setText(String.format(Locale.ROOT,"#%06X",rgb&0xffffff));form.invalidate();});
            b.setContentDescription(String.format(Locale.ROOT,"Цвет #%06X",rgb&0xffffff)); b.setBackgroundTintList(ColorStateList.valueOf(rgb));
            b.setLayoutParams(new LinearLayout.LayoutParams(dp(38),dp(38)));
        }
        LinearLayout dims=row(); form.addView(dims);
        TextView w=label("",15),h=label("",15); LinearLayout preview=column();
        Runnable refresh=()->{
            w.setText(""+draft.shape.w); h.setText(""+draft.shape.h); preview.removeAllViews();
            Board board=new Board(null,null); board.editing=draft; board.cell=dp(30); addScrollable(preview,board,draft.shape);
        };
        for(int axis=0;axis<2;axis++){
            final boolean width=axis==0; dims.addView(label(width?"Ш":"В",15));
            for(int delta:new int[]{-1,1}){
                if(delta==1)dims.addView(width?w:h);
                button(dims,delta==-1?"−":"+",()->{
                    int nw=draft.shape.w+(width?delta:0),nh=draft.shape.h+(width?0:delta);
                    if(nw<1||nh<1)return;
                    draft.shape=draft.shape.resize(nw,nh);refresh.run();
                });
            }
        }
        form.addView(label("Касайтесь ячеек, чтобы менять форму",14));form.addView(preview);refresh.run();
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle(existing!=null?"Редактирование":grid?(parent.isEmpty()?"Новый инвентарь":"Новое отделение"):"Новый предмет")
            .setView(scroller).setNegativeButton("Отмена",null).setPositiveButton("Сохранить",null).create();
        dialog.setOnShowListener(d->dialog.getButton(-1).setOnClickListener(v->{
            String title=name.getText().toString().trim(); if(title.isEmpty()){name.setError("Введите название");return;}
            String hex=color.getText().toString().trim();
            if(!hex.matches("#[0-9a-fA-F]{6}")){color.setError("Например #638977");return;}
            if(draft.shape.cells.isEmpty()){toast("Включите хотя бы одну ячейку");return;}
            change(()->{
                Entry e=existing==null?draft:existing;
                e.name=title;e.icon=icon.getText().toString().trim();e.color=Color.parseColor(hex);e.shape=draft.shape;
                if(desc!=null)e.description=desc.getText().toString();
                if(existing==null){
                    e.parent=parent;model.entries.add(e);
                    if(grid&&!parent.isEmpty())model.find(parent).open=true;
                    if(!grid)selected=e.id;
                }
                model.edited(e);
            });
            dialog.dismiss();
        })); dialog.show();
    }

    final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    void rect(Canvas c,int color,float x,float y,float w,float h){
        paint.setColor(color);c.drawRect(x,y,x+w,y+h,paint);
    }
    void drawItem(Canvas c,Entry e,int size,int left,int top,int fill,boolean mark){
        c.save();c.translate(left,top); Shape s=e.shape;
        int first=s.cells.nextSetBit(0);
        for(int i=first;i>=0;i=s.cells.nextSetBit(i+1)){
            int x=i%s.w,y=i/s.w,l=x*size,t=y*size;
            rect(c,fill,l,t,size,size);
        }
        int edge=mark?ink:0x66000000, stroke=mark?dp(2):dp(1);
        for(int i=first;i>=0;i=s.cells.nextSetBit(i+1)){
            int x=i%s.w,y=i/s.w,l=x*size,t=y*size;
            if(!s.has(x-1,y))rect(c,edge,l,t,stroke,size);
            if(!s.has(x+1,y))rect(c,edge,l+size-stroke,t,stroke,size);
            if(!s.has(x,y-1))rect(c,edge,l,t,size,stroke);
            if(!s.has(x,y+1))rect(c,edge,l,t+size-stroke,size,stroke);
        }
        if(first>=0){
            int x=first%s.w*size,y=first/s.w*size;
            c.save();c.clipRect(x,y,x+size,y+size);paint.setColor(-1);paint.setShadowLayer(2,0,1,ink);
            paint.setTextSize(size*.55f);paint.setTextAlign(Paint.Align.CENTER);
            c.drawText(e.icon,x+size*.5f,y+size*.70f,paint);paint.clearShadowLayer();c.restore();
        }
        c.restore();
    }
    final class Board extends View {
        final Entry grid,tile;
        Entry editing,pressed;
        int cell,downCol,downRow,active;
        float startX,startY;
        boolean moved;
        final Runnable hold=this::beginHold;
        void beginHold(){
            if(pressed==null||moved||dragged!=null)return;
            getParent().requestDisallowInterceptTouchEvent(true);
            source=this;dragged=pressed;grabX=grid==null?downCol:downCol-pressed.x;grabY=grid==null?downRow:downRow-pressed.y;
            int[] pos=where(this);pointerX=pos[0]+startX;pointerY=pos[1]+startY;
            ghost=new Ghost();root.addView(ghost,new FrameLayout.LayoutParams(-1,-1));
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);postOnAnimation(tick);invalidate();
        }
        Board(Entry grid,Entry tile){super(InventoryActivity.this);this.grid=grid;this.tile=tile;setClickable(true);}
        @Override protected void onMeasure(int widthSpec,int heightSpec){
            Entry canvas=editing!=null?editing:grid;
            if(canvas==null){super.onMeasure(widthSpec,heightSpec);return;}
            // HorizontalScrollView measures its child with an unspecified width.
            setMeasuredDimension(resolveSize(canvas.shape.w*cell,widthSpec),
                resolveSize(canvas.shape.h*cell,heightSpec));
        }
        @Override protected void onDraw(Canvas c){
            if(tile!=null){
                drawItem(c,tile,cell,0,0,tile==dragged?line:tile.color,tile.id.equals(selected));
                paint.setColor(ink);paint.setTextAlign(Paint.Align.LEFT);paint.setTextSize(dp(16));
                c.drawText(tile.name,Math.max(dp(46),tile.shape.w*cell+dp(8)),getHeight()/2f-paint.ascent()/3,paint);return;
            }
            Entry base=editing!=null?editing:grid; Shape s=base.shape;
            Rect clip=c.getClipBounds();
            for(int y=Math.max(0,clip.top/cell);y<Math.min(s.h,clip.bottom/cell+1);y++)
                for(int x=Math.max(0,clip.left/cell);x<Math.min(s.w,clip.right/cell+1);x++){
                    boolean on=s.has(x,y); int color=on?(editing!=null?base.color:(0x30000000|(base.color&0xffffff))):0xffd8dcd8;
                    rect(c,color,x*cell,y*cell,cell-1,cell-1);
                    if(!on){paint.setColor(0xffb9c3b9);c.drawLine(x*cell,y*cell,(x+1)*cell,(y+1)*cell,paint);}
                }
            if(grid!=null)for(Entry e:model.children(grid.id,false))
                drawItem(c,e,cell,e.x*cell,e.y*cell,e==dragged?line:e.color,e.id.equals(selected));
        }
        Entry at(int x,int y){
            if(tile!=null)return tile;
            if(grid!=null) for(Entry e:model.children(grid.id,false))if(e.shape.has(x-e.x,y-e.y))return e;
            return null;
        }
        @Override public boolean performClick(){super.performClick();return true;}
        @Override public boolean onTouchEvent(MotionEvent ev){
            float x=ev.getX(),y=ev.getY(); int col=(int)Math.floor(x/cell),row=(int)Math.floor(y/cell);
            switch(ev.getActionMasked()){
                case MotionEvent.ACTION_DOWN:
                    active=ev.getPointerId(0);startX=x;startY=y;downCol=col;downRow=row;moved=false;
                    pressed=at(col,row);
                    if(tile!=null&&!tile.shape.has(col,row)){
                        int first=tile.shape.cells.nextSetBit(0);downCol=first%tile.shape.w;downRow=first/tile.shape.w;
                    }
                    if(pressed!=null)postDelayed(hold,250);return true;
                case MotionEvent.ACTION_MOVE:
                    if(ev.getPointerId(0)!=active)break;
                    if(source==this){pointerX=ev.getRawX();pointerY=ev.getRawY();ghost.invalidate();}
                    else if(Math.hypot(x-startX,y-startY)>ViewConfiguration.get(getContext()).getScaledTouchSlop()){
                        moved=true;removeCallbacks(hold);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    removeCallbacks(hold);
                    if(source==this){pointerX=ev.getRawX();pointerY=ev.getRawY();finishDrag(true);}
                    else if(!moved){performClick();
                        if(editing!=null&&col>=0&&row>=0&&col<editing.shape.w&&row<editing.shape.h){
                            editing.shape.cells.flip(row*editing.shape.w+col);invalidate();
                        } else if(pressed!=null)select(pressed);
                        else if(grid!=null){
                            Entry e=model.find(selected);
                            if(e!=null){if(model.fits(e,e.shape,grid,col,row))place(e,grid,col,row);else toast("Предмет здесь не помещается");}
                        }
                    }
                    pressed=null;return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(hold);pressed=null;moved=true;if(source==this)finishDrag(false);return true;
            }
            return true;
        }
        @Override protected void onDetachedFromWindow(){removeCallbacks(hold);super.onDetachedFromWindow();}
    }
    int[] where(View v){int[] pos=new int[2];v.getLocationOnScreen(pos);return pos;}
    Board target(){
        int[] screen=where(scroll);
        if(pointerY<screen[1]||pointerY>=screen[1]+scroll.getHeight())return null;
        for(Board b:boards){
            if(b.grid==null)continue;
            Rect r=new Rect();if(!b.getLocalVisibleRect(r))continue;
            int[] p=where(b);
            if(r.contains((int)Math.floor(pointerX-p[0]),(int)Math.floor(pointerY-p[1])))return b;
        }
        return null;
    }
    int[] location(Board b){
        int[] p=where(b);
        return new int[]{(int)Math.floor((pointerX-p[0])/b.cell)-grabX,(int)Math.floor((pointerY-p[1])/b.cell)-grabY};
    }
    int velocity(float pos,int extent){
        int edge=Math.min(dp(64),extent/4);
        if(edge==0)return 0;
        float fraction=pos<edge?(pos-edge)/edge:pos>extent-edge?(pos-extent+edge)/edge:0;
        return Math.round(dp(12)*Math.max(-1,Math.min(1,fraction)));
    }
    final Runnable tick=new Runnable(){public void run(){
        if(ghost==null)return;
        int[] p=where(scroll);scroll.scrollBy(0,velocity(pointerY-p[1],scroll.getHeight()));
        Board b=target();if(b!=null){
            HorizontalScrollView strip=(HorizontalScrollView)b.getParent();
            strip.scrollBy(velocity(pointerX-where(strip)[0],strip.getWidth()),0);
        }
        ghost.invalidate();ghost.postOnAnimation(this);
    }};
    final class Ghost extends View {
        Ghost(){super(InventoryActivity.this);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
        @Override protected void onDraw(Canvas c){
            Board b=target();int size=b==null?source.cell:b.cell;int[] origin=where(this);
            int left=(int)pointerX-origin[0]-grabX*size-size/2,top=(int)pointerY-origin[1]-grabY*size-size/2;
            boolean valid=false;
            if(b!=null){
                int[] loc=location(b),p=where(b);left=p[0]-origin[0]+loc[0]*size;top=p[1]-origin[1]+loc[1]*size;
                valid=model.fits(dragged,dragged.shape,b.grid,loc[0],loc[1]);
            }
            drawItem(c,dragged,size,left,top,valid?0xb528a85d:0xb5cf453e,true);
        }
    }
    void place(Entry e,Entry g,int x,int y){change(()->{e.parent=g.id;e.x=x;e.y=y;selected=e.id;});}
    void finishDrag(boolean drop){
        Board b=drop?target():null;int[] loc=b==null?null:location(b);
        Entry e=dragged;Board old=source;root.removeView(ghost);ghost=null;source=null;dragged=null;
        old.getParent().requestDisallowInterceptTouchEvent(false);old.invalidate();
        if(b!=null&&model.fits(e,e.shape,b.grid,loc[0],loc[1]))place(e,b.grid,loc[0],loc[1]);
    }
    @Override protected void onPause(){if(source!=null)finishDrag(false);ZoningExternalBackups.get(this).flush();super.onPause();}
}
