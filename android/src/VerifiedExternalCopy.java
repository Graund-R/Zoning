package garden.zoning.local;

import java.io.*;
import java.util.*;

/** Pure backup I/O policy, separated from Android document-provider access. */
final class VerifiedExternalCopy {
    interface Store {
        String create(String name) throws Exception;
        void write(String id,byte[] content) throws Exception;
        byte[] read(String id) throws Exception;
        void delete(String id) throws Exception;
    }
    static String write(Store store,String name,byte[] content) throws Exception {
        if(content.length>ZoningBackupFormat.MAX_BYTES)throw new IOException("Копия слишком большая (более 32 МБ)");
        String id=store.create(name);
        if(id==null||id.isEmpty())throw new IOException("Провайдер не создал файл");
        try {
            store.write(id,content);
            if(!Arrays.equals(content,store.read(id)))throw new IOException("Проверка записанного файла не пройдена");
            return id;
        }catch(Exception e){
            // Only remove the file created by this exact transaction.
            try{store.delete(id);}catch(Exception ignored){}
            throw e;
        }
    }
    static List<String> oldestOwnAutos(List<String> oldestFirst,Set<String> currentDocs,int keep) {
        List<String> present=new ArrayList<>();
        for(String id:oldestFirst)if(currentDocs.contains(id)&&!present.contains(id))present.add(id);
        return new ArrayList<>(present.subList(0,Math.max(0,present.size()-keep)));
    }
}
