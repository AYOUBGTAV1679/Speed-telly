package dev.sprintbridge.client;

import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.List;

final class OffsetLayout {
    interface Action { void run() throws IOException; }
    interface View {
        void button(int x, int row, int width, String label, Action action);
        void slider(int row, OffsetEditor.Knob axis);
        void close();
    }
    static void build(OffsetEditor e, View v, int width) {
        int half = (width - 4) / 2;
        int third = (width - 8) / 3;
        if (e.browsing) {
            v.button(0,0,half,"Parent folder",()->{
                Path parent = e.folder == null ? null : e.folder.getParent();
                if (parent != null) e.open(parent);
                else {
                    e.folder = null; e.entries = new java.util.ArrayList<>();
                    for (java.io.File f : java.io.File.listRoots()) e.entries.add(f.toPath());
                    e.page = 0;
                }
            });
            v.button(half+4,0,half,"Downloads",e::openDownloads);
            for (int i=0; i<OffsetEditor.ROWS && e.page*OffsetEditor.ROWS+i<e.entries.size(); i++) {
                Path p=e.entries.get(e.page*OffsetEditor.ROWS+i);
                String name=p.getFileName()==null ? p.toString() : p.getFileName().toString();
                v.button(0,2+i,width,(Files.isDirectory(p)?"[Folder] ":"")+name,()->e.select(p));
            }
            v.button(0,8,width,"Back to offsets",()->{ e.browsing=false; e.page=0; });
        } else {
            if (e.group == OffsetProfile.Group.FIVE) {
                v.button(0,0,2*third+4,"Gain key opens with 5BF: " + (e.draft.fiveFlat ? "On" : "Off"),
                        () -> e.draft.fiveFlat = !e.draft.fiveFlat);
            } else {
                v.button(0,0,third,"Side preset",()->e.choose(false));
                v.button(third+4,0,third,"Center preset",()->e.choose(true));
            }
            v.button(2*(third+4),0,width-2*(third+4),"Offsets: "+(e.draft.enabled?"On":"Off"),()->e.draft.enabled=!e.draft.enabled);
            OffsetProfile.Group[] groups = OffsetProfile.Group.values();
            // Leave more room for long tab names at small GUI scales.
            int[] units = {0, 53, 90, 127, 192, 247, 296, 328};
            for (int i = 0; i < groups.length; i++) {
                OffsetProfile.Group group = groups[i];
                int left = units[i] * (width + 4) / units[groups.length];
                int right = units[i+1] * (width + 4) / units[groups.length] - 4;
                String label = e.group == group ? "[" + group.label + "]" : group.label;
                v.button(left, 1, right - left, label, () -> {
                    e.group = group;
                    e.page = 0;
                    e.status = "";
                });
            }
            List<OffsetEditor.Knob> axes=e.axes();
            for(int i=0;i<OffsetEditor.ROWS && e.page*OffsetEditor.ROWS+i<axes.size();i++)
                v.slider(2+i,axes.get(e.page*OffsetEditor.ROWS+i));
            v.button(0,7,third,"Import file",e::openDownloads);
            v.button(third+4,7,third,"Export file",e::export);
            v.button(2*(third+4),7,width-2*(third+4),"Reset to default",()->e.choose(true));
            v.button(0,8,half,"Cancel",v::close);
            v.button(half+4,8,half,"Apply",()->{e.apply();v.close();});
        }
        v.button(0,6,half,"<  Page "+(e.page+1)+"/"+e.pages(),()->e.turnPage(-1));
        v.button(half+4,6,half,"Next  >",()->e.turnPage(1));
    }
}
