package studio.rinnco.frame;
class Check {
 public static void main(String[] args){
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
