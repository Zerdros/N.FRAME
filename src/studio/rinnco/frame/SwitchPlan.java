package studio.rinnco.frame;

// The UI owns mutations. Worker callbacks carry the revision that produced them.
final class SwitchPlan {
    static final int DELAY=220;
    volatile int revision;
    boolean pending;
    int request(){pending=true;return ++revision;}
    void cancel(){pending=false;revision++;}
    boolean consume(int ticket){
        if(!pending||ticket!=revision)return false;
        pending=false;return true;
    }
    static int effective(int shutter,int fps){return Math.max(shutter,fps);}
    static int supported(int fps,String[] problems){
        if(problems==null)return fps;
        for(int i=0;i<3;i++)if(VideoMode.rates[i]==fps&&problems[i]==null)return fps;
        if(problems[1]==null)return 30;
        if(problems[0]==null)return 24;
        return problems[2]==null?60:0;
    }
    // Camera2 handler only. Never hand a pending open to a stale onClosed.
    static final class Gate {
        Object owner;
        Runnable next;
        void acquire(Object key,Runnable start){
            if(owner!=null){next=()->acquire(key,start);return;}
            owner=key;
            start.run();
        }
        void release(Object key){
            if(owner!=key)return;
            owner=null;
            Runnable resume=next;next=null;
            if(resume!=null)resume.run();
        }
    }
}
