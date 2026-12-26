package cn.craftpilot;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import java.util.*;
import java.util.concurrent.*;
import java.lang.ref.WeakReference;

/** Receipts never survive a level reload. No client world may invalidate a server receipt. */
public final class ConstructionLedger {
    private record Receipt(String project,BlockState expected,boolean pending){}
    private static final Map<Level,ConstructionLedger> levels=new WeakHashMap<>();
    private record Cached(WeakReference<Level> level,ConstructionLedger ledger){}
    private static volatile Cached recent;
    private final ConcurrentMap<Long,Receipt> claims=new ConcurrentHashMap<>();
    static synchronized ConstructionLedger of(Level level){
        var ledger=levels.computeIfAbsent(level,ignored->new ConstructionLedger());
        recent=new Cached(new WeakReference<>(level),ledger);return ledger;
    }
    public static void changed(Level level,BlockPos pos,BlockState old,BlockState state){
        var cache=recent;if(cache==null||level.isClientSide())return;
        ConstructionLedger ledger;
        if(cache.level.get()==level)ledger=cache.ledger;
        else synchronized(ConstructionLedger.class){ledger=levels.get(level);}
        if(ledger==null||ledger.claims.isEmpty())return;
        var key=pos.asLong();var previous=ledger.claims.get(key);if(previous==null)return;
        if(previous.pending&&old.isAir()&&previous.expected==state)
            ledger.claims.replace(key,previous,new Receipt(previous.project,state,false));
        else ledger.claims.remove(key,previous);
    }
    void own(String id,BlockPos pos,BlockState state){if(claims.size()<100000)claims.put(pos.asLong(),new Receipt(id,state,false));}
    void arm(String id,BlockPos pos,BlockState expected){
        if(claims.size()>=100000||claims.putIfAbsent(pos.asLong(),new Receipt(id,expected,true))!=null)
            throw new IllegalStateException("临时支撑位置已保留，无法确认归属");
    }
    boolean owns(String id,BlockPos pos,BlockState state){
        var receipt=claims.get(pos.asLong());
        return receipt!=null&&!receipt.pending&&receipt.project.equals(id)&&receipt.expected==state;
    }
    void discard(String id,BlockPos pos){
        claims.computeIfPresent(pos.asLong(),(key,r)->r.project.equals(id)?null:r);
    }
}
