package garden.zoning.local;

import org.json.*;
import java.util.*;

/** Item locations reference grids. Grids reference their owning item, or the root. */
final class InventoryModel {
    static final class Shape {
        final int w, h;
        final BitSet cells;
        Shape(int w, int h) {
            this(w,h,true);
        }
        Shape(int w,int h,boolean filled) {
            this.w=w; this.h=h;
            int size=Math.multiplyExact(w,h);
            cells=new BitSet();
            if(filled)cells.set(0,size);
        }
        boolean has(int x,int y) { return x>=0 && y>=0 && x<w && y<h && cells.get(y*w+x); }
        Shape resize(int width,int height) {
            Shape next=new Shape(width,height);
            for(int y=0;y<Math.min(h,height);y++) for(int x=0;x<Math.min(w,width);x++)
                next.cells.set(y*width+x,has(x,y));
            return next;
        }
        Shape rotate() {
            Shape next=new Shape(h,w);
            next.cells.clear();
            for(int i=cells.nextSetBit(0);i>=0;i=cells.nextSetBit(i+1))
                next.cells.set((i%w)*h+h-1-i/w);
            return next;
        }
    }
    static final class Entry {
        final String id;
        final boolean grid;
        String name, icon, description="", parent="";
        int color, x, y;
        Shape shape;
        boolean open;
        Entry(boolean grid,String name,String icon,int color,Shape shape) {
            this(UUID.randomUUID().toString(),grid,name,icon,color,shape);
        }
        Entry(String id,boolean grid,String name,String icon,int color,Shape shape) {
            this.id=id; this.grid=grid; this.name=name; this.icon=icon; this.color=color; this.shape=shape; open=grid;
        }
        JSONObject json() throws JSONException {
            JSONArray mask=new JSONArray();
            for(long word:shape.cells.toLongArray()) mask.put(Long.toString(word));
            return new JSONObject().put("id",id).put("grid",grid).put("name",name).put("icon",icon)
                .put("color",color).put("text",description).put("parent",parent).put("x",x).put("y",y)
                .put("width",shape.w).put("height",shape.h).put("mask",mask).put("open",open);
        }
        Entry(JSONObject data,boolean fresh) throws JSONException {
            this(fresh?UUID.randomUUID().toString():data.getString("id"),data.getBoolean("grid"),data.getString("name"),
                data.getString("icon"),data.getInt("color"),new Shape(data.getInt("width"),data.getInt("height"),false));
            JSONArray mask=data.getJSONArray("mask");
            long[] words=new long[mask.length()];
            for(int i=0;i<words.length;i++) words[i]=Long.parseLong(mask.getString(i));
            shape.cells.clear(); shape.cells.or(BitSet.valueOf(words));
            description=data.optString("text"); parent=data.getString("parent");
            x=data.getInt("x"); y=data.getInt("y"); open=data.getBoolean("open");
        }
    }
    final List<Entry> entries=new ArrayList<>();
    Entry find(String id) {
        for(Entry e:entries) if(e.id.equals(id)) return e;
        return null;
    }
    List<Entry> children(String parent, boolean grids) {
        List<Entry> result=new ArrayList<>();
        for(Entry e:entries) if(e.grid==grids && e.parent.equals(parent)) result.add(e);
        return result;
    }
    boolean fits(Entry item,Shape shape,Entry grid,int x,int y) {
        if(grid==null || !grid.grid || item.grid) return false;
        for(Entry p=grid;p!=null;p=find(p.parent)) if(p==item) return false;
        List<Entry> others=children(grid.id,false);
        for(int i=shape.cells.nextSetBit(0);i>=0;i=shape.cells.nextSetBit(i+1)) {
            int col=x+i%shape.w, row=y+i/shape.w;
            if(!grid.shape.has(col,row)) return false;
            for(Entry other:others) if(other!=item && other.shape.has(col-other.x,row-other.y)) return false;
        }
        return true;
    }
    void loose(Entry item) { item.parent=""; item.x=item.y=0; }
    void edited(Entry e) {
        if(e.grid) {
            for(Entry child:children(e.id,false)) if(!fits(child,child.shape,e,child.x,child.y)) loose(child);
        } else if(!e.parent.isEmpty() && !fits(e,e.shape,find(e.parent),e.x,e.y)) loose(e);
    }
    void delete(Entry e) {
        if(e.grid) for(Entry child:children(e.id,false)) loose(child);
        else for(Entry grid:children(e.id,true)) delete(grid);
        entries.remove(e);
    }
    Entry copy(Entry source,String parent) throws JSONException {
        Entry clone=new Entry(source.json(),true);
        clone.parent=parent; entries.add(clone);
        for(Entry child:children(source.id,!source.grid)) copy(child,clone.id);
        return clone;
    }
    String snapshot() throws JSONException {
        JSONArray list=new JSONArray();
        for(Entry e:entries) list.put(e.json());
        return list.toString();
    }
    void restore(String snapshot) throws JSONException {
        JSONArray list=new JSONArray(snapshot);
        List<Entry> parsed=new ArrayList<>();
        for(int i=0;i<list.length();i++) parsed.add(new Entry(list.getJSONObject(i),false));
        entries.clear(); entries.addAll(parsed);
    }
}
