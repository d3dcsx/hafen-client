package me.ender.gob;

import haven.*;
import haven.res.ui.obj.buddy.Buddy;

import java.util.HashMap;
import java.util.Map;

public class KinInfo {
    private static final Map<Long, KinInfo> cache = new HashMap<>();
    /* Buddy/village-mate status arrives from the server separately from (and
     * sometimes slightly after) a gob's basic model data, and the buddy list
     * widget itself is only populated once GameUI has finished its own setup.
     * Either gap makes an ally look like a complete stranger for a moment, so
     * hold off on the foe verdict for a bit rather than guessing. */
    private static final double KIN_GRACE_S = 1.5;

    public static final String VILLAGE_MATE_NAME = "haven.res.ui.obj.buddy_v.Vilmate";

    private static Class<? extends GAttrib> VILLAGER;

    public final int group;
    public final String name;
    public final Tex rname;
    public final boolean isVillager;

    private KinInfo(BuddyWnd.Buddy b, boolean isVillager) {
	this.isVillager = isVillager;
	if(b != null) {
	    this.group = b.group;
	    this.name = b.name;
	    this.rname = b.rname().tex();
	} else {
	    this.group = 0;
	    this.name = "";
	    this.rname = null;
	}
    }

    /**How a player gob relates to us. Never jumps straight to FOE: while the
     * answer is still UNKNOWN the caller is expected to ask again on a later
     * frame, which is what {@link Gob} keeps the tags dirty for.*/
    public enum Kin {
	FRIEND, FOE, UNKNOWN
    }

    public static KinInfo from(Gob gob, Map<Class<? extends GAttrib>, GAttrib> attrs) {
	return resolve(gob, attrs).info;
    }

    public static KinInfo cached(long gobId) {
	return cache.get(gobId);
    }

    public static Kin classify(Gob gob, Map<Class<? extends GAttrib>, GAttrib> attrs) {
	Resolution res = resolve(gob, attrs);
	if(res.info != null) {
	    gob.kinUnresolvedSince = 0;
	    //foe if in RED(2) group, or in WHITE(0) - the ungrouped default - and not a village mate
	    return (res.info.group == 2 || (res.info.group == 0 && !res.info.isVillager)) ? Kin.FOE : Kin.FRIEND;
	}

	double now = Utils.rtime();
	if(gob.kinUnresolvedSince == 0) {
	    gob.kinUnresolvedSince = now;
	    return Kin.UNKNOWN;
	}
	if(now - gob.kinUnresolvedSince < KIN_GRACE_S) {
	    return Kin.UNKNOWN;
	}
	/* Out of grace. Someone the server never labelled as kin at all is a
	 * stranger; someone it did label but whose buddy entry we still cannot
	 * look up is at least kin to us, so don't cry foe over them. */
	return res.hasKinAttr ? Kin.FRIEND : Kin.FOE;
    }

    private static Resolution resolve(Gob gob, Map<Class<? extends GAttrib>, GAttrib> attrs) {
	Buddy buddy = null;
	GAttrib villager = null;
	if(VILLAGER == null && attrs != null) {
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
	if(buddy == null && villager == null) {
	    return Resolution.STRANGER;
	}

	BuddyWnd.Buddy b = null;
	if(buddy != null) {
	    GameUI gui = gob.context(GameUI.class);
	    if(gui == null || gui.buddies == null) {
		return Resolution.PENDING;
	    }
	    b = gui.buddies.find(buddy.id);
	    if(b == null) {
		/* Server says this one is kin but the list hasn't caught up.
		 * Defaulting to White/ungrouped here is what used to get read
		 * as "confirmed stranger" and fire a false warning. */
		return Resolution.PENDING;
	    }
	}

	KinInfo info = new KinInfo(b, villager != null);
	cache.put(gob.id, info);
	return new Resolution(info, true);
    }

    public static boolean isKinInfo(Class<? extends GAttrib> cls) {
	if(Buddy.class == cls) {return true;}
	return VILLAGE_MATE_NAME.equals(cls.getName());
    }

    private static class Resolution {
	/**Nothing marks this gob as kin at all.*/
	static final Resolution STRANGER = new Resolution(null, false);
	/**Marked as kin, but we can't tell which group yet.*/
	static final Resolution PENDING = new Resolution(null, true);

	final KinInfo info;
	final boolean hasKinAttr;

	Resolution(KinInfo info, boolean hasKinAttr) {
	    this.info = info;
	    this.hasKinAttr = hasKinAttr;
	}
    }
}
