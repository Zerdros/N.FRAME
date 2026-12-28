package studio.rinnco.frame;

public class CadenceCheck {
    public static void main(String[] args){
        for(int fps:new int[]{24,30,60}){
            Cadence stable=new Cadence(fps),late=new Cadence(fps);
            int total=3600*fps;
            for(int i=0;i<total;i++){
                stable.add((i^1)*1000000L/fps);
                if(i!=total-2)late.add(i*1000000L/fps);
            }
            stable.finish();late.finish();
            assert stable.count==total && !stable.warn();
            assert late.warn() && late.gaps==1 && late.count==total-1;
            assert Math.abs(late.average()-fps)<.01;
        }
        Cadence dup=new Cadence(24);
        dup.add(0);dup.add(0);dup.add(83333);dup.finish();
        assert dup.repeated==1 && dup.gaps==1 && dup.warn();
        Cadence slow=new Cadence(24);
        for(int i=0;i<120;i++)slow.add(i*45000L);
        slow.finish();
        assert slow.warn() && slow.gaps==0;
        System.out.println("Cadence OK");
    }
}
