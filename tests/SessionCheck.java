package studio.rinnco.frame;

public class SessionCheck {
    public static void main(String[] args){
        SessionLog s=new SessionLog(0,200);
        s.sample(2000,3200,48,36,"thermal=1");
        s.sample(2000,3200,48,36,"ignore");
        s.sample(4000,4200,96,84,"thermal=2");
        assert s.report().contains("cpu_pct_1core=150.0 input_fps=24.00 submitted_fps=18.00");
        assert s.report().contains("cpu_pct_1core=50.0 input_fps=24.00 submitted_fps=24.00");
        assert !s.report().contains("ignore");
        for(int i=0;i<100000;i++)s.add(i,"event");
        assert s.report().length()<241000 && s.report().contains("TRUNCATED");
        System.out.println("Session report OK");
    }
}
