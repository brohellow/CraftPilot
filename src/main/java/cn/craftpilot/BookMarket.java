package cn.craftpilot;
import net.minecraft.client.Minecraft;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.enchantment.Enchantment;
import java.util.*;
import java.nio.file.*;
import static cn.craftpilot.SurvivalHands.item;

/** Only offers shown by the merchant interface are cached. Prices stay estimates until the next visit. */
final class BookMarket {
    private record Offer(String key,int level,String price,int remaining,long observed){}
    private static final Map<String,Offer> recent=new LinkedHashMap<>();
    private static Path active;
    private static java.lang.ref.WeakReference<MerchantMenu> seen;
    private static int seenSize;
    private static long capturedAt;
    private static void enter(Minecraft m){
        Path file=Journal.project(Journal.world(m)).resolve("book-offers.json");
        if(file.equals(active))return;
        recent.clear();active=file;seen=null;
        try{
            if(Files.isRegularFile(file)&&Files.size(file)<=160000)
                for(var e:Journal.JSON.fromJson(Files.readString(file),Offer[].class))
                    if(e!=null&&e.key!=null&&e.key.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")&&e.price!=null&&e.price.length()<140&&e.level>=1&&e.level<=255&&recent.size()<160)
                        recent.put(e.key+" "+e.level,e);
        }catch(Exception ignored){}
    }
    static void capture(Minecraft m,MerchantMenu menu){
        if(menu.getOffers().isEmpty()||!Sense.solo(m))return;
        long now=System.currentTimeMillis();
        if(seen!=null&&seen.get()==menu&&seenSize==menu.getOffers().size()&&now-capturedAt<10000)return;
        enter(m);seen=new java.lang.ref.WeakReference<>(menu);seenSize=menu.getOffers().size();capturedAt=now;boolean changed=false;
        for(var offer:menu.getOffers()){
            var book=offer.getResult().get(DataComponents.STORED_ENCHANTMENTS);
            if(book==null||book.isEmpty())continue;
            String price=MenuLens.brief(offer.getCostA())+(offer.getCostB().isEmpty()?"":" + "+MenuLens.brief(offer.getCostB()));
            for(var key:book.keySet()){
                String id=key.unwrapKey().map(k->k.identifier().toString()).orElse("");
                if(id.isBlank())continue;
                int level=book.getLevel(key);
                var e=new Offer(id,level,price,Math.max(0,offer.getMaxUses()-offer.getUses()),now);
                recent.remove(id+" "+level);recent.put(id+" "+level,e);changed=true;
            }
        }
        while(recent.size()>160)recent.remove(recent.keySet().iterator().next());
        if(changed)Journal.save(active,recent.values().toArray());
    }
    static List<String> suggestions(Minecraft m,ItemStack base,Set<net.minecraft.core.Holder<Enchantment>> planned,List<String> missing,boolean any){
        enter(m);var out=new ArrayList<String>();var registry=m.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        for(var e:recent.values().stream().sorted(Comparator.comparingInt(Offer::level).reversed()).toList()){
            if(!any&&(!e.key.startsWith("minecraft:")||!missing.contains(e.key.substring(10))))continue;
            if(e.remaining<1||System.currentTimeMillis()-e.observed>7L*24*3600*1000)continue;
            var key=registry.get(Identifier.tryParse(e.key)).orElse(null);
            if(key==null||!key.value().canEnchant(base)||base.getEnchantments().getLevel(key)>=e.level
                ||planned.stream().anyMatch(k->!k.equals(key)&&!Enchantment.areCompatible(k,key)))continue;
            boolean available=false;
            for(int i=0;i<36;i++){
                var candidate=m.player.getInventory().getItem(i);if(ProtectedStacks.locked(candidate))continue;
                var book=candidate.get(DataComponents.STORED_ENCHANTMENTS);
                if(book!=null&&book.getLevel(key)>=e.level){available=true;break;}
            }
            if(!available){planned.add(key);missing.remove(e.key.substring(e.key.indexOf(':')+1));out.add(e.key+" "+e.level+" · "+e.price+" · 余 "+e.remaining);}
        }
        return out;
    }
}
