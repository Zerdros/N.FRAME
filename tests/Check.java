package studio.rinnco.frame;
class Check {
 public static void main(String[] args){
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
