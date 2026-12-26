package com.gentastic.isle.data
import android.content.Context
class Prefs(c:Context){private val p=c.getSharedPreferences("isle",0)
 var enabled get()=p.getBoolean("enabled",true); set(v)=p.edit().putBoolean("enabled",v).apply()
 var media get()=p.getBoolean("media",true); set(v)=p.edit().putBoolean("media",v).apply()
 var peeks get()=p.getBoolean("peeks",true); set(v)=p.edit().putBoolean("peeks",v).apply()
 var assistant get()=p.getBoolean("assistant",false); set(v)=p.edit().putBoolean("assistant",v).apply()
 var size get()=p.getFloat("size",1f); set(v)=p.edit().putFloat("size",v).apply()}
