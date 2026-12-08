/*
 * Cairn360 by AtomicHD - https://www.youtube.com/atomichd
 * Licensed under the Cairn360 License (LICENSE.txt): derived versions must credit AtomicHD.
 */
package cairn;

import cairn.host.CairnHost;

/**
 * ZombieBuddy entry point (javaPkgName=cairn). ZombieBuddy applies every @Patch class in this
 * package automatically; this only announces that Cairn loaded.
 */
public class Main {
    public static void main(String[] args) {
        CairnHost.log("Cairn " + CairnHost.VERSION + " loaded. Games start in the normal view; F7 = Isometric 3D, again = Overview 3D, again = normal. Hold F7 = the Cairn menu, F8 = next ARF shader pack (off by default), Ctrl+F7 = photo mode.");
    }
}
