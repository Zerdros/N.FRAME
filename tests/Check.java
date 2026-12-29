package studio.rinnco.frame;
class Check {
 public static void main(String[] args){
    assert VideoMode.nextRate(24,false,null)==30;
    assert VideoMode.nextRate(30,false,null)==24;
    assert VideoMode.nextRate(30,true,null)==60;
    assert VideoMode.nextRate(60,true,null)==24;
    assert VideoMode.nextRate(30,true,new String[]{null,null,"x"})==24;
    assert VideoMode.nextRate(24,true,new String[]{null,"x","x"})==24;
  assert VideoMode.retryRate(60,new String[]{null,null,"no"})==30;
  assert VideoMode.retryRate(60,new String[]{null,"no","no"})==24;
  assert VideoMode.retryRate(30,new String[]{"no","no",null})==0;
  assert VideoMode.retryRate(24,null)==0;
  assert VideoMode.betterRange(60,30,60,-1);
  assert VideoMode.betterRange(60,60,60,30);
  assert !VideoMode.betterRange(60,15,60,30);
  assert !VideoMode.betterRange(60,30,30,-1);
  assert !VideoMode.betterRange(60,30,120,-1);
  assert !VideoMode.betterRange(30,15,30,-1);
  assert VideoMode.betterRange(30,30,30,-1);
  assert VideoMode.quadrant(0,49)==0;
  assert VideoMode.quadrant(0,270)==270;
  assert VideoMode.quadrant(270,359)==0;
  assert VideoMode.mediaAngle(90,270,false)==0;
  assert VideoMode.mediaAngle(90,90,false)==180;
  assert VideoMode.mediaAngle(270,270,true)==0;
  assert VideoMode.fastEnough(16666667,60);
  assert !VideoMode.fastEnough(33333333,60);
  assert VideoMode.fastEnough(33333333,30);
  assert VideoMode.orientation(90,0,false,false,0)==90;
  assert VideoMode.orientation(90,90,false,true,0)==0;
  for(boolean land:new boolean[]{true,false})for(int display=0;display<360;display+=90)
    for(int sensor=0;sensor<360;sensor+=90)for(int correction=0;correction<4;correction++)
      for(boolean front:new boolean[]{true,false}){
        int rot=VideoMode.orientation(sensor,display,front,land,correction);
        assert (rot%180==0)==(land!=(correction==1||correction==2));
      }
  float[] base={.8f,0,0,0,0,-.9f,0,0,0,0,1,0,.1f,.95f,0,1};
  for(int n=0;n<3;n++){
    float[] m=base.clone();if(n>0)Crop.adjust(m,n);Crop.sensorAxes(m);
    for(int i=0;i<16;i++)assert Math.abs(m[i]-base[i])<.00001;
  }
  for(int width:new int[]{1920,3840})for(int mode=0;mode<4;mode++){
    Crop c=new Crop(width,mode);
    String[] r=Crop.names[mode].split(":");
    assert c.w*Integer.parseInt(r[1])==c.h*Integer.parseInt(r[0]);
    assert c.w%2==0 && c.h%2==0;
    for(int rot=0;rot<360;rot+=90){
      for(int[] screen:new int[][]{{1260,1836},{1260,2240},{1080,1920},{720,1000}}){
        boolean horizontal=rot%180==0;
        int w=c.previewWidth(horizontal,screen[0],screen[1],true);
        int h=Math.min(screen[1],c.previewHeight(horizontal,w));
        assert w==screen[0];
        float[] uv=c.preview(rot,w,h);
        double dx=Math.hypot((uv[2]-uv[0])*width,(uv[3]-uv[1])*width*9/16);
        double dy=Math.hypot((uv[4]-uv[0])*width,(uv[5]-uv[1])*width*9/16);
        assert Math.abs(w*dy/dx-h)<1.1;
        int fit=c.previewWidth(horizontal,screen[0],screen[1],false);
        assert fit<=screen[0] && c.previewHeight(horizontal,fit)<=screen[1]+3;
      }
      float[] a=c.uv(rot,false),b=c.uv(rot,true);
      for(int i=0;i<8;i++){
        assert a[i]>=0 && a[i]<=1;
        assert a[i]==b[i^4];
      }
      double length=Math.hypot((a[2]-a[0])*width,(a[3]-a[1])*width*9/16);
      assert Math.abs(length-(rot%180==0?c.w:c.h))<.01;
    }
    System.out.println(Crop.names[mode]+" "+c.w+"x"+c.h);
  }
 }
}
