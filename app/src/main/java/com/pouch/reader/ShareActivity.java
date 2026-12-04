package com.pouch.reader;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import org.json.JSONArray;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
public class ShareActivity extends Activity {
 @Override public void onCreate(Bundle b){super.onCreate(b);boolean queued=false;
  if(Intent.ACTION_SEND.equals(getIntent().getAction())){
   String text=getIntent().getStringExtra(Intent.EXTRA_TEXT);
   if(text!=null){Matcher m=Pattern.compile("https?://[^\s<>]+",Pattern.CASE_INSENSITIVE).matcher(text);
    if(m.find()){String url=m.group().replaceAll("[.,;]+$","");try{
     android.content.SharedPreferences p=getSharedPreferences("pouch",MODE_PRIVATE);
     JSONArray arr=new JSONArray(p.getString("pending","[]"));arr.put(url);
     queued=p.edit().putString("pending",arr.toString()).commit();
    }catch(Exception ignored){}}
   }
  }
  if(queued)android.widget.Toast.makeText(getApplicationContext(),"Added to Pouch",android.widget.Toast.LENGTH_SHORT).show();
  finish();
 }
}
