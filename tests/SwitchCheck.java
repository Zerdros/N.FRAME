package studio.rinnco.frame;

import java.util.concurrent.*;
class SwitchCheck {
    public static void main(String[] args) throws Exception {
        for(int gap:new int[]{50,100,150}){
            for(int kind=0;kind<4;kind++){
                SwitchPlan plan=new SwitchPlan();
                int fps=24,width=1920,mode=0,applied=0;
                for(int tap=0;tap<20;tap++){
                    switch(kind==3?tap%3:kind){
                        case 0:fps=VideoMode.nextRate(fps,true,null);break;
                        case 1:width=5760-width;break;
                        default:mode=(mode+1)%4;
                    }
                    int ticket=plan.request();
                    assert plan.pending; // surfaceChanged must not request a second open
                    assert !plan.consume(ticket-1);
                    if((tap==19||gap>=SwitchPlan.DELAY)&&plan.consume(ticket))applied++;
                }
                assert applied==1&&!plan.pending;
                assert !plan.consume(plan.revision);
                if(kind==3)assert width==3840&&mode==2&&fps==30;
                int paused=plan.request();plan.cancel();assert !plan.consume(paused);
            }
        }
        SwitchPlan.Gate gate=new SwitchPlan.Gate();
        Object a=new Object(),b=new Object(),c=new Object();
        StringBuilder opened=new StringBuilder();
        gate.acquire(a,()->opened.append("a"));
        gate.acquire(b,()->opened.append("b"));
        gate.acquire(c,()->opened.append("c"));
        assert opened.toString().equals("a");
        gate.release(a);gate.release(a);
        assert gate.owner==c&&opened.toString().equals("ac");
        gate.release(c);assert gate.owner==null;
        for(int mask=0;mask<8;mask++)for(int target:VideoMode.rates){
            String[] errors=new String[3];
            for(int i=0;i<3;i++)if((mask&(1<<i))!=0)errors[i]="x";
            int rate=SwitchPlan.supported(target,errors);
            assert (rate==0)==(mask==7);
            for(int i=0;i<3;i++){
                if(VideoMode.rates[i]==target&&errors[i]==null)assert rate==target;
                if(VideoMode.rates[i]==rate)assert errors[i]==null;
            }
        }
        assert SwitchPlan.effective(48,60)==60&&SwitchPlan.effective(48,24)==48;
        assert CodecStop.finish(()->true,1000);
        assert !CodecStop.finish(()->{throw new IllegalStateException();},1000);
        CountDownLatch blocked=new CountDownLatch(1);
        try{
            CodecStop.finish(()->{blocked.await();return true;},40);
            throw new AssertionError("timeout missed");
        }catch(TimeoutException expected){}finally{blocked.countDown();}
        System.out.println("Switch bursts, revision, camera gate, fallback, exposure and codec timeout OK");
    }
}
