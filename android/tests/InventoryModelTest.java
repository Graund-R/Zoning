package garden.zoning.local;

import static garden.zoning.local.InventoryModel.*;

public final class InventoryModelTest {
    static final InventoryModel m=new InventoryModel();
    static Entry add(boolean grid,String name,String parent,int w,int h){
        Entry e=new Entry(grid,name,"",0,new Shape(w,h));
        e.parent=parent; m.entries.add(e); return e;
    }
    static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args) throws Exception {
        Entry bag=add(false,"Рюкзак","",2,2);
        bag.shape.cells.clear(1);
        Entry shelf=add(true,"Полка","",3,2);
        shelf.shape.cells.clear(1);
        check(m.fits(bag,bag.shape,shelf,0,0));
        check(!m.fits(bag,bag.shape.rotate(),shelf,0,0));
        check(!m.fits(bag,bag.shape,shelf,2,0));
        Entry obstacle=add(false,"Камень",shelf.id,1,1);
        check(!m.fits(bag,bag.shape,shelf,0,0));m.loose(obstacle);
        bag.parent=shelf.id;
        Entry pocket=add(true,"Карман",bag.id,2,2);
        Entry wallet=add(false,"Кошелёк",pocket.id,1,1);
        Entry slot=add(true,"Карты",wallet.id,1,1);
        Entry card=add(false,"Карта",slot.id,1,1);
        check(!m.fits(bag,bag.shape,pocket,0,0));
        check(!m.fits(bag,new Shape(1,1),slot,0,0));
        String original=m.snapshot();
        Entry copy=m.copy(bag,"");
        Entry otherPocket=m.children(copy.id,true).get(0);
        Entry otherWallet=m.children(otherPocket.id,false).get(0);
        Entry otherSlot=m.children(otherWallet.id,true).get(0);
        check(!m.children(otherSlot.id,false).get(0).id.equals(card.id));
        m.delete(bag);
        check(m.find(pocket.id)==null && wallet.parent.isEmpty() && m.find(card.id)==card);
        check(m.find(otherWallet.id)!=null);
        String after=m.snapshot(); m.restore(original);check(m.snapshot().equals(original));
        m.restore(after);check(m.snapshot().equals(after));
        m.restore(original); shelf=m.find(shelf.id);bag=m.find(bag.id);
        shelf.shape=shelf.shape.resize(1,1);m.edited(shelf);check(bag.parent.isEmpty());
        check(m.find(wallet.id).parent.equals(pocket.id));
        Shape originalShape=bag.shape;
        Shape rotated=originalShape.rotate().rotate().rotate().rotate();
        check(originalShape.cells.equals(rotated.cells));
        bag.parent=shelf.id;m.delete(shelf);check(bag.parent.isEmpty());
        System.out.println("Inventory model checks passed");
    }
}
