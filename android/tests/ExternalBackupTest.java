package garden.zoning.local;

import org.json.*;
import java.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

public final class ExternalBackupTest {
    interface Checked {void run() throws Exception;}
    static void check(boolean value)throws Exception{if(!value)throw new AssertionError();}
    static void rejects(Checked task)throws Exception{try{task.run();}catch(Exception expected){return;}throw new AssertionError("Expected failure");}
    static final class FakeStore implements VerifiedExternalCopy.Store {
        final Map<String,byte[]> data=new HashMap<>();
        boolean denied=false,shortWrite=false;int seq;
        public String create(String name)throws Exception{if(denied)throw new IOException("Access refused");String id="doc"+(++seq);data.put(id,new byte[0]);return id;}
        public void write(String id,byte[] content){data.put(id,shortWrite?Arrays.copyOf(content,content.length-1):content.clone());}
        public byte[] read(String id){return data.get(id);}
        public void delete(String id){data.remove(id);}
    }
    public static void main(String[] args)throws Exception{
        JSONObject map=new JSONObject("{\"img\":\"data:image/png;base64,iVBORw0KGgo=\",\"W\":1000,\"H\":1000,\"zones\":[{\"id\":\"z\",\"cx\":10,\"cy\":20,\"w\":40,\"h\":50,\"rot\":0,\"color\":\"#12ab34\",\"done\":123}],\"flags\":[{\"date\":\"2027-01-01\",\"x\":0.2,\"y\":0.3}],\"offset\":9,\"custom\":\"preserve\"}");
        InventoryModel m=new InventoryModel();
        InventoryModel.Entry shelf=new InventoryModel.Entry(true,"Полка","S",1,new InventoryModel.Shape(2,2));
        InventoryModel.Entry bag=new InventoryModel.Entry(false,"Рюкзак","B",2,new InventoryModel.Shape(1,1));
        bag.parent=shelf.id;bag.description="описание";
        InventoryModel.Entry pocket=new InventoryModel.Entry(true,"Карман","P",3,new InventoryModel.Shape(1,1));
        pocket.parent=bag.id;
        InventoryModel.Entry item=new InventoryModel.Entry(false,"Карта","C",4,new InventoryModel.Shape(1,1));
        item.parent=pocket.id;
        m.entries.add(shelf);m.entries.add(bag);m.entries.add(pocket);m.entries.add(item);
        JSONObject snap=ZoningBackupFormat.snapshot(map.toString(),m.snapshot(),true);
        String packed=ZoningBackupFormat.pack(snap);
        JSONObject verified=ZoningBackupFormat.unpack(packed);
        check(verified.getJSONObject("map").toString().equals(map.toString()));
        check(verified.getJSONArray("inventory").toString().equals(m.snapshot()));
        check(verified.getBoolean("automatic"));
        check(ZoningBackupFormat.digest("abc").equals("ungWv48Bz+pBQUDeXa4iI7ADYaOWF3qctBD/YfIAFa0="));
        JSONObject prior=new JSONObject(packed);
        prior.put("payload",prior.getString("payload").replace("preserve","corrupt"));
        rejects(()->ZoningBackupFormat.unpack(prior.toString()));
        JSONObject broken=new JSONObject(snap.toString());broken.getJSONObject("map").getJSONArray("flags").getJSONObject(0).put("x",3);
        rejects(()->ZoningBackupFormat.unpack(ZoningBackupFormat.pack(broken)));
        JSONObject brokenInventory=new JSONObject(snap.toString());brokenInventory.getJSONArray("inventory").getJSONObject(1).put("parent","missing");
        rejects(()->ZoningBackupFormat.unpack(ZoningBackupFormat.pack(brokenInventory)));
        rejects(()->ZoningBackupFormat.legacy("{\"zones\":[],\"img\":\"https://bad.example/x.jpg\"}"));
        JSONObject legacy=ZoningBackupFormat.legacy("{\"zones\":[{\"id\":\"l\",\"x\":0.1,\"y\":0.2,\"w\":0.3,\"h\":0.4,\"color\":\"#abcdef\"}],\"W\":1000,\"H\":1000}");
        check(legacy.getJSONArray("zones").length()==1);
        byte[] bytes=packed.getBytes(StandardCharsets.UTF_8);
        FakeStore store=new FakeStore();store.data.put("unrelated",new byte[]{9});
        String manual=VerifiedExternalCopy.write(store,"manual.json",bytes);
        check(Arrays.equals(store.data.get(manual),bytes));
        store.shortWrite=true;
        rejects(()->VerifiedExternalCopy.write(store,"bad.json",bytes));
        check(store.data.size()==2&&store.data.containsKey("unrelated")&&Arrays.equals(store.data.get(manual),bytes));
        store.shortWrite=false;store.denied=true;
        rejects(()->VerifiedExternalCopy.write(store,"no-access.json",bytes));
        check(store.data.size()==2);
        List<String> toDelete=VerifiedExternalCopy.oldestOwnAutos(Arrays.asList("a","b","deleted","c","d","e","f","g"),
            new HashSet<>(Arrays.asList("a","b","c","d","e","f","g","unrelated","manual")),5);
        check(toDelete.equals(Arrays.asList("a","b")));
        System.out.println("PASS: v1 complete map/photo/flag/unknown fields and nested inventory, legacy coordinates, checksums, corrupt map/inventory rejection, verified writes, denied/truncated write preservation, own-only retention");
    }
}
