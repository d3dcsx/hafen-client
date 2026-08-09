package me.ender.gob;

import haven.*;
import haven.res.ui.obj.buddy.Buddy;

import java.util.HashMap;
import java.util.Map;

public class KinInfo {
    private static final Map<Long, KinInfo> cache = new HashMap<>();
    /* Buddy/village-mate status arrives from the server separately from (and
     * sometimes slightly after) a gob's basic model data, so kin() briefly
     * returns null for players who are actually buddied. Give that a short
     * grace period before treating "unknown" as final, so e.g. a Purple ally
     * doesn't trigger the foe warning during the gap. */
    private static final Map<Long, Double> unresolvedSince = new HashMap<>();
    private static final double KIN_GRACE_S = 1.5;

    public static final String VILLAGE_MATE_NAME = "haven.res.ui.obj.buddy_v.Vilmate";
    
    private static Class<? extends GAttrib> VILLAGER;
    
    public final int group;
    public final String name;
    public final Tex rname;
    public final boolean isVillager;
    
    private KinInfo(Gob gob, int id, boolean isVillager) {
	this.isVillager = isVillager;
	GameUI gui = gob.context(GameUI.class);
	BuddyWnd.Buddy b;
	
	if(gui != null && gui.buddies != null && (b = gui.buddies.find(id)) != null) {
	    this.group = b.group;
	    this.name = b.name;
	    this.rname = b.rname().tex();
	} else {
	    this.group = 0;
	    this.name = "";
	    this.rname = null;
	}
    }
    
    public static KinInfo from(Gob gob, Map<Class<? extends GAttrib>, GAttrib> attrs) {
	Buddy buddy = null;
	GAttrib villager = null;
	if(VILLAGER == null) {
	    for (Map.Entry<Class<? extends GAttrib>, GAttrib> entry : attrs.entrySet()) {
		Class<? extends GAttrib> key = entry.getKey();
		GAttrib value = entry.getValue();
		if(value instanceof Buddy) {
		    buddy = (Buddy) value;
		}
		if(VILLAGER == null && VILLAGE_MATE_NAME.equals(key.getName())) {
		    VILLAGER = key;
		    villager = value;
		}
	    }
	}
	if(buddy == null) {
	    buddy = gob.getattr(Buddy.class);
	}
	if(villager == null && VILLAGER != null) {
	    villager = gob.getattr(VILLAGER);
	}
	if(buddy != null || villager != null) {
	    KinInfo info = from(gob, buddy, villager);
	    if(info != null) {
		cache.put(gob.id, info);
	    }
	    return info;
	}
	return null;
    }

    public static KinInfo cached(long gobId) {
	return cache.get(gobId);
    }

    private static KinInfo from(Gob gob, Buddy buddy, GAttrib villager) {
	if(buddy != null) {
	    /* The buddy list widget (gui.buddies) is populated once GameUI
	     * finishes its own setup, which can be slightly later than when
	     * nearby players' Buddy attributes first arrive (e.g. right after
	     * login). Rather than defaulting to White/ungrouped below and
	     * having that misread as "confirmed unknown", report unresolved
	     * so isFoe()'s grace period applies instead. */
	    GameUI gui = gob.context(GameUI.class);
	    if(gui == null || gui.buddies == null) {
		return null;
	    }
	}
	int id = buddy != null ? buddy.id : -1;
	return new KinInfo(gob, id, villager != null);
    }
    
    public static boolean isFoe(Gob gob) {
	KinInfo ki = gob.kin();
	if(ki != null) {
	    unresolvedSince.remove(gob.id);
	    //mark as foe if in RED(2) group or WHITE(0) and not villager
	    return ki.group == 2 || ki.group == 0 && !ki.isVillager;
	}
	double now = Utils.rtime();
	Double since = unresolvedSince.get(gob.id);
	if(since == null) {
	    unresolvedSince.put(gob.id, now);
	    return false;
	}
	return (now - since) >= KIN_GRACE_S;
    }
    
    public static boolean isKinInfo(Class<? extends GAttrib> cls) {
	if(Buddy.class == cls) {return true;}
	return VILLAGE_MATE_NAME.equals(cls.getName());
    }
}
