package cn.craftpilot;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;

/** Offline path planner checks. No player, world or GL context is needed. */
public final class NavCheck {
    private static final BlockPos ORIGIN=new BlockPos(0,0,0);
    private static final class Floor implements Navigator.Grid {
        final Set<BlockPos> free=new HashSet<>(), blocked=new HashSet<>();
        @Override public boolean stand(BlockPos p){return free.contains(p);}
        @Override public boolean open(BlockPos p){return !blocked.contains(p);}
        Floor add(int x,int y,int z){free.add(new BlockPos(x,y,z));return this;}
    }

    private static List<BlockPos> path(Floor floor,BlockPos target,double radius,Set<Navigator.Edge> denied) {
        var search=new Navigator.Search(ORIGIN,target,radius,denied);
        for(int i=0;i<100;i++){
            List<BlockPos> path=search.step(floor,1);
            if(path==null)continue;
            BlockPos pos=ORIGIN;
            for(var step:path){
                assert Math.abs(step.getX()-pos.getX())+Math.abs(step.getZ()-pos.getZ())==1;
                assert Math.abs(step.getY()-pos.getY())<=1;
                assert floor.stand(step) && floor.transition(pos,step);
                pos=step;
            }
            if(!path.isEmpty())assert pos.distSqr(target)<=radius*radius;
            return path;
        }
        throw new AssertionError("search did not terminate");
    }

    public static void main(String[] args){
        Floor flat=new Floor();
        for(int x=0;x<=6;x++)for(int z=-1;z<=1;z++)flat.add(x,0,z);
        BlockPos goal=ORIGIN.east(6);
        assert path(flat,goal,0,Set.of()).size()==6;
        assert path(flat,goal,1.6,Set.of()).size()==5;
        assert path(flat,goal,0,Set.of(new Navigator.Edge(ORIGIN,ORIGIN.east()))).size()==8;
        assert SprintLine.clear(flat,.5,.5,goal,7,true);
        flat.blocked.add(ORIGIN.east(3).above(2));
        assert SprintLine.clear(flat,.5,.5,goal,7,false);
        assert !SprintLine.clear(flat,.5,.5,goal,7,true);
        flat.blocked.clear();
        flat.free.remove(ORIGIN.east(3));
        assert !SprintLine.clear(flat,.5,.5,goal,7,false);
        assert path(flat,goal,0,Set.of()).size()==8;
        assert path(flat,ORIGIN.east(3),0,Set.of()).isEmpty();
        Floor step=new Floor().add(0,0,0).add(1,1,0).add(2,0,0);
        assert path(step,ORIGIN.east(2),0,Set.of()).size()==2;
        step.blocked.add(ORIGIN.above(3));
        assert path(step,ORIGIN.east(2),0,Set.of()).isEmpty();
        step.blocked.clear();
        step.blocked.add(ORIGIN.east(2).above(2));
        assert path(step,ORIGIN.east(2),0,Set.of()).isEmpty();
        Floor drop=new Floor().add(0,0,0).add(1,-2,0);
        assert path(drop,new BlockPos(1,-2,0),0,Set.of()).isEmpty();
        Floor corner=new Floor().add(0,0,0).add(1,0,1);
        assert path(corner,new BlockPos(1,0,1),0,Set.of()).isEmpty();
        System.out.println("PASS navigation: detour, radius, replanning, step, drop, clearance, corner");
    }
}
