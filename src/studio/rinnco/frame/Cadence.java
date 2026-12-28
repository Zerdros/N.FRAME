package studio.rinnco.frame;

// Track presentation timestamps in constant memory. A small reorder window
// tolerates streams whose decode order differs from display order.
final class Cadence {
    private final long[] queue=new long[17];
    private final int target;
    private int used;
    long first=-1,last=-1,longest,count,gaps,repeated,backwards;
    Cadence(int target){this.target=target;}
    void add(long t){
        int i=used++;
        while(i>0 && queue[i-1]>t){queue[i]=queue[i-1];i--;}
        queue[i]=t;
        if(used==queue.length)emit();
    }
    void finish(){while(used>0)emit();}
    private void emit(){
        long t=queue[0];
        System.arraycopy(queue,1,queue,0,--used);
        if(first<0)first=t;
        if(last>=0){
            long d=t-last;
            if(d<0){backwards++;return;}
            if(d==0)repeated++;
            if(d*target>1500000L)gaps++;
            longest=Math.max(longest,d);
        }
        count++;last=t;
    }
    double average(){return last>first?(count-1)*1e6/(last-first):0;}
    boolean warn(){return gaps+repeated+backwards>0 || count>=12 && Math.abs(average()-target)>.5;}
}
