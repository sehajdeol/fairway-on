using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;

// Turns OpenStreetMap golf data (Overpass JSON with geometry) into the compact courses.json the app bundles.
public static class CourseBuilder {
    public class Pt { public double Lat, Lon; public Pt(double a, double b) { Lat = a; Lon = b; } }
    public class Feat {
        public string Kind; public string Key; public List<Pt> Pts; public Dictionary<string, object> Tags;
        public Pt C; public bool Closed; public Course Owner;
    }
    public class Course {
        public string Key; public string Name;
        public List<List<Pt>> Rings = new List<List<Pt>>();
        public double MinLat = 90, MaxLat = -90, MinLon = 180, MaxLon = -180, Area;
        public List<Feat> Holes = new List<Feat>();
        public List<Feat> Shapes = new List<Feat>();
        public Pt Centre { get { return new Pt((MinLat + MaxLat) / 2, (MinLon + MaxLon) / 2); } }
        public void Add(List<Pt> ring) {
            Rings.Add(ring); Area += RingArea(ring);
            foreach (var p in ring) {
                MinLat = Math.Min(MinLat, p.Lat); MaxLat = Math.Max(MaxLat, p.Lat);
                MinLon = Math.Min(MinLon, p.Lon); MaxLon = Math.Max(MaxLon, p.Lon);
            }
        }
        public bool InBox(Pt p, double pad) {
            return p.Lat >= MinLat - pad && p.Lat <= MaxLat + pad && p.Lon >= MinLon - pad && p.Lon <= MaxLon + pad;
        }
        public bool Contains(Pt p) {
            if (!InBox(p, 0)) return false;
            foreach (var r in Rings) if (InRing(p, r)) return true;
            return false;
        }
    }

    static double D(object o) { return Convert.ToDouble(o, CultureInfo.InvariantCulture); }
    static string Tag(Dictionary<string, object> t, string k) {
        object v; return t != null && t.TryGetValue(k, out v) ? v as string : null;
    }
    static List<Pt> Geom(object g) {
        var l = new List<Pt>(); var arr = g as object[]; if (arr == null) return l;
        foreach (var o in arr) {
            var d = o as Dictionary<string, object>; if (d == null) continue;
            l.Add(new Pt(D(d["lat"]), D(d["lon"])));
        }
        return l;
    }
    static bool Same(Pt a, Pt b) { return Math.Abs(a.Lat - b.Lat) < 1e-9 && Math.Abs(a.Lon - b.Lon) < 1e-9; }

    /** Metres between two points (flat-earth approximation, fine at golf-course scale). */
    public static double M(Pt a, Pt b) {
        double k = Math.Cos(a.Lat * Math.PI / 180);
        double dy = (a.Lat - b.Lat) * 110540, dx = (a.Lon - b.Lon) * 111320 * k;
        return Math.Sqrt(dx * dx + dy * dy);
    }
    /** Metres from p to segment a-b. */
    static double SegDist(Pt p, Pt a, Pt b) {
        double k = Math.Cos(p.Lat * Math.PI / 180);
        double ax = (a.Lon - p.Lon) * 111320 * k, ay = (a.Lat - p.Lat) * 110540;
        double bx = (b.Lon - p.Lon) * 111320 * k, by = (b.Lat - p.Lat) * 110540;
        double dx = bx - ax, dy = by - ay, len = dx * dx + dy * dy;
        double t = len == 0 ? 0 : Math.Max(0, Math.Min(1, -(ax * dx + ay * dy) / len));
        double x = ax + t * dx, y = ay + t * dy;
        return Math.Sqrt(x * x + y * y);
    }
    static double LineDist(Pt p, List<Pt> l) {
        if (l.Count == 1) return M(p, l[0]);
        double best = double.MaxValue;
        for (int i = 0; i + 1 < l.Count; i++) best = Math.Min(best, SegDist(p, l[i], l[i + 1]));
        return best;
    }
    static bool InRing(Pt p, List<Pt> r) {
        bool c = false;
        for (int i = 0, j = r.Count - 1; i < r.Count; j = i++) {
            if (((r[i].Lat > p.Lat) != (r[j].Lat > p.Lat)) &&
                (p.Lon < (r[j].Lon - r[i].Lon) * (p.Lat - r[i].Lat) / (r[j].Lat - r[i].Lat) + r[i].Lon)) c = !c;
        }
        return c;
    }
    static double RingArea(List<Pt> r) {
        if (r.Count < 3) return 0;
        double a = 0, la0 = r[0].Lat, lo0 = r[0].Lon;
        for (int i = 0, j = r.Count - 1; i < r.Count; j = i++)
            a += ((r[j].Lon - lo0) + (r[i].Lon - lo0)) * ((r[j].Lat - la0) - (r[i].Lat - la0));
        return Math.Abs(a / 2);
    }
    static Pt Centroid(List<Pt> r, bool closed) {
        if (!closed || r.Count < 4) {
            double la = 0, lo = 0; foreach (var p in r) { la += p.Lat; lo += p.Lon; }
            return new Pt(la / r.Count, lo / r.Count);
        }
        double la0 = r[0].Lat, lo0 = r[0].Lon, A = 0, cx = 0, cy = 0;
        for (int i = 0, j = r.Count - 1; i < r.Count; j = i++) {
            double xj = r[j].Lon - lo0, yj = r[j].Lat - la0, xi = r[i].Lon - lo0, yi = r[i].Lat - la0;
            double f = xj * yi - xi * yj; A += f; cx += (xj + xi) * f; cy += (yj + yi) * f;
        }
        if (Math.Abs(A) < 1e-16) return Centroid(r, false);
        A *= 0.5;
        return new Pt(la0 + cy / (6 * A), lo0 + cx / (6 * A));
    }
    /** Joins the outer ways of a multipolygon into rings. */
    static List<List<Pt>> Rings(List<List<Pt>> ways) {
        var res = new List<List<Pt>>(); var open = new List<List<Pt>>();
        foreach (var w in ways) {
            if (w.Count < 2) continue;
            if (Same(w[0], w[w.Count - 1])) res.Add(w); else open.Add(new List<Pt>(w));
        }
        while (open.Count > 0) {
            var cur = open[0]; open.RemoveAt(0); bool grew = true;
            while (!Same(cur[0], cur[cur.Count - 1]) && grew) {
                grew = false;
                for (int i = 0; i < open.Count; i++) {
                    var w = open[i]; var end = cur[cur.Count - 1];
                    if (Same(end, w[0])) cur.AddRange(w.Skip(1));
                    else if (Same(end, w[w.Count - 1])) { var rv = new List<Pt>(w); rv.Reverse(); cur.AddRange(rv.Skip(1)); }
                    else continue;
                    open.RemoveAt(i); grew = true; break;
                }
            }
            res.Add(cur);
        }
        return res;
    }
    /** Douglas-Peucker simplification with a tolerance in metres. */
    static List<Pt> Simplify(List<Pt> pts, double tol) {
        if (pts.Count < 3) return pts;
        var keep = new bool[pts.Count]; keep[0] = keep[pts.Count - 1] = true;
        var st = new Stack<int[]>(); st.Push(new[] { 0, pts.Count - 1 });
        while (st.Count > 0) {
            var s = st.Pop(); int a = s[0], b = s[1]; double md = 0; int mi = -1;
            for (int i = a + 1; i < b; i++) { double d = SegDist(pts[i], pts[a], pts[b]); if (d > md) { md = d; mi = i; } }
            if (mi >= 0 && md > tol) { keep[mi] = true; st.Push(new[] { a, mi }); st.Push(new[] { mi, b }); }
        }
        var r = new List<Pt>(); for (int i = 0; i < pts.Count; i++) if (keep[i]) r.Add(pts[i]);
        return r;
    }
    static int I(double v) { return (int)Math.Round(v * 1e5); }
    /** Writes points as deltas in 1e-5 degree units, the first one relative to origin. */
    static void Enc(StringBuilder sb, List<Pt> pts, Pt origin) {
        int pla = I(origin.Lat), plo = I(origin.Lon); bool first = true; sb.Append('[');
        foreach (var p in pts) {
            int la = I(p.Lat), lo = I(p.Lon), dla = la - pla, dlo = lo - plo;
            if (!first && dla == 0 && dlo == 0) continue;
            if (!first) sb.Append(',');
            sb.Append(dla).Append(',').Append(dlo); pla = la; plo = lo; first = false;
        }
        sb.Append(']');
    }
    static int Num(string s) {
        if (s == null) return 0; var m = Regex.Match(s, @"\d+");
        int v; return m.Success && int.TryParse(m.Value, out v) ? v : 0;
    }

    // Courses with hole data but no name in OpenStreetMap, labelled by where they are (from a reverse lookup).
    static readonly Dictionary<string, string> Unnamed = new Dictionary<string, string> {
        { "w43934796", "Unnamed course – Claremont (Pickering)" },
        { "w70049974", "Unnamed course – West Lincoln" },
        { "w138183591", "Unnamed course – Preston (Cambridge)" },
        { "w179540392", "Unnamed course – Welland" },
        { "w285491738", "Unnamed course – Mono" },
        { "w324279361", "Unnamed course – Lake Ridge Rd (Pickering)" },
        { "w458585280", "Unnamed course – Willodell Rd (Niagara Falls)" },
    };

    static readonly Regex NotACourse = new Regex(
        @"driving|range|dome|academy|association|practice|putter|putting|fun cent|sports park|learning|simulator|mini",
        RegexOptions.IgnoreCase);

    public static string Run(string coursesPath, string featPath, string outPath, string reportPath) {
        var js = new JavaScriptSerializer(); js.MaxJsonLength = int.MaxValue;
        var log = new StringBuilder();

        // Courses
        var all = new List<Course>();
        var cj = (Dictionary<string, object>)js.DeserializeObject(File.ReadAllText(coursesPath));
        foreach (Dictionary<string, object> el in (object[])cj["elements"]) {
            object tg; el.TryGetValue("tags", out tg);
            var c = new Course { Key = ((string)el["type"]).Substring(0, 1) + el["id"], Name = Tag(tg as Dictionary<string, object>, "name") };
            var ways = new List<List<Pt>>();
            if ((string)el["type"] == "way") { object g; if (el.TryGetValue("geometry", out g)) ways.Add(Geom(g)); }
            else {
                object mem; if (el.TryGetValue("members", out mem))
                    foreach (Dictionary<string, object> m in (object[])mem) {
                        object role, g; m.TryGetValue("role", out role); var rs = role as string;
                        if ((rs == "outer" || rs == "") && m.TryGetValue("geometry", out g)) ways.Add(Geom(g));
                    }
            }
            foreach (var r in Rings(ways)) if (r.Count >= 3) c.Add(r);
            if (c.Rings.Count == 0) continue;
            var ce = c.Centre;
            if (ce.Lon > -79.06 && ce.Lat < 43.5) continue;  // New York State side of the Niagara River
            if (c.Name != null) c.Name = Regex.Replace(c.Name.Trim(), @"\s+", " ");
            all.Add(c);
        }
        // Several polygons with one name (a course drawn in parts) become one course.
        var courses = new List<Course>();
        foreach (var c in all) {
            Course same = c.Name == null ? null : courses.FirstOrDefault(o => o.Name == c.Name && M(o.Centre, c.Centre) < 3000);
            if (same == null) courses.Add(c); else foreach (var r in c.Rings) same.Add(r);
        }
        log.AppendLine(string.Format("course polygons: {0}, after merging: {1}", all.Count, courses.Count));

        Func<Pt, Course> owner = p => {
            Course best = null;
            foreach (var c in courses) if (c.Contains(p) && (best == null || c.Area < best.Area)) best = c;
            if (best != null) return best;
            double bd = double.MaxValue;
            foreach (var c in courses) if (c.InBox(p, 0.002)) { double d = M(p, c.Centre); if (d < bd) { bd = d; best = c; } }
            return best;
        };

        // Holes, greens, fairways, bunkers, tees and water
        var fj = (Dictionary<string, object>)js.DeserializeObject(File.ReadAllText(featPath));
        int dropped = 0;
        foreach (Dictionary<string, object> el in (object[])fj["elements"]) {
            object tg, g; el.TryGetValue("tags", out tg); var tags = tg as Dictionary<string, object>;
            if (!el.TryGetValue("geometry", out g)) continue;
            var pts = Geom(g); if (pts.Count < 2) continue;
            string golf = Tag(tags, "golf"), kind;
            switch (golf) {
                case "hole": kind = "H"; break; case "green": kind = "g"; break; case "fairway": kind = "f"; break;
                case "bunker": kind = "b"; break; case "tee": kind = "t"; break;
                case "water_hazard": case "lateral_water_hazard": kind = "w"; break;
                default: continue;
            }
            var f = new Feat { Kind = kind, Key = "w" + el["id"], Pts = pts, Tags = tags };
            f.Closed = pts.Count >= 4 && Same(pts[0], pts[pts.Count - 1]);
            f.C = Centroid(pts, f.Closed);
            f.Owner = kind == "H" ? (owner(pts[pts.Count / 2]) ?? owner(pts[pts.Count - 1]) ?? owner(pts[0])) : owner(f.C);
            if (f.Owner == null) { if (kind == "H") dropped++; continue; }
            if (kind == "H") f.Owner.Holes.Add(f); else f.Owner.Shapes.Add(f);
        }
        log.AppendLine("holes outside any course: " + dropped);

        // Unnamed polygons that hold holes usually belong to the named course next door.
        foreach (var c in courses.Where(x => x.Name == null && x.Holes.Count > 0).ToList()) {
            var near = courses.Where(o => o.Name != null && o != c).OrderBy(o => M(o.Centre, c.Centre)).FirstOrDefault();
            if (near != null && M(near.Centre, c.Centre) < 1500) {
                near.Holes.AddRange(c.Holes); near.Shapes.AddRange(c.Shapes); courses.Remove(c);
            } else { string label; if (Unnamed.TryGetValue(c.Key, out label)) c.Name = label; }
        }

        var sb = new StringBuilder(); var rep = new StringBuilder();
        rep.AppendLine("course,holes,par_known,green_shape,status");
        sb.Append("{\"v\":1,\"attribution\":\"© OpenStreetMap contributors (ODbL)\",\"courses\":[");
        bool firstCourse = true; int nFull = 0, nPart = 0, nNone = 0;
        foreach (var c in courses.Where(x => x.Name != null).OrderBy(x => x.Name)) {
            if (c.Holes.Count == 0 && NotACourse.IsMatch(c.Name)) continue;
            var loops = Loops(c.Holes.Where(h => Num(Tag(h.Tags, "ref")) > 0).ToList());
            var greens = c.Shapes.Where(s => s.Kind == "g").ToList();
            for (int li = 0; li < Math.Max(1, loops.Count); li++) {
                var loop = loops.Count == 0 ? new List<Feat>() : loops[li];
                string name = loops.Count > 1 ? c.Name + " – " + (char)('A' + li) : c.Name;
                if (!firstCourse) sb.Append(','); firstCourse = false;
                // Total holes to create: a complete nine stays 9, anything else gets at least 18 so missing holes can be mapped by hand.
                int maxRef = loop.Count == 0 ? 0 : loop.Max(x => Num(Tag(x.Tags, "ref")));
                int total = loop.Count >= 9 && maxRef <= 9 ? 9 : Math.Max(maxRef, 18);
                sb.Append("{\"N\":").Append(total).Append(",\"k\":").Append(js.Serialize(c.Key + (loops.Count > 1 ? "-" + (char)('A' + li) : "")))
                  .Append(",\"n\":").Append(js.Serialize(name))
                  .Append(",\"la\":").Append(I(c.Centre.Lat)).Append(",\"lo\":").Append(I(c.Centre.Lon)).Append(",\"h\":[");
                int parKnown = 0, greenShape = 0; bool firstHole = true;
                foreach (var h in loop.OrderBy(x => Num(Tag(x.Tags, "ref")))) {
                    var line = h.Pts; var tee = line[0]; var end = line[line.Count - 1];
                    int par = Num(Tag(h.Tags, "par")); if (par < 3 || par > 6) par = 0; else parKnown++;
                    // Centre of the green: the green shape at the end of the hole line, else the line's end point.
                    var green = greens.Where(gr => gr.Closed && InRing(end, gr.Pts)).FirstOrDefault()
                        ?? greens.Where(gr => M(gr.C, end) < 45).OrderBy(gr => M(gr.C, end)).FirstOrDefault();
                    var centre = green != null ? green.C : end; if (green != null) greenShape++;
                    if (!firstHole) sb.Append(','); firstHole = false;
                    sb.Append("{\"n\":").Append(Num(Tag(h.Tags, "ref"))).Append(",\"p\":").Append(par)
                      .Append(",\"t\":[").Append(I(tee.Lat)).Append(',').Append(I(tee.Lon)).Append(']')
                      .Append(",\"c\":[").Append(I(centre.Lat)).Append(',').Append(I(centre.Lon)).Append(']')
                      .Append(",\"l\":"); Enc(sb, Simplify(line, 1.0), tee);
                    sb.Append(",\"s\":[");
                    bool firstShape = true;
                    foreach (var s in c.Shapes) {
                        if (LineDist(s.C, line) > 70) continue;
                        // Each shape is drawn on the hole whose line is nearest, plus greens and tees on their own hole.
                        var nearest = loop.OrderBy(o => LineDist(s.C, o.Pts)).First();
                        if (nearest != h) continue;
                        if (!firstShape) sb.Append(','); firstShape = false;
                        sb.Append("{\"k\":\"").Append(s.Kind).Append("\",\"p\":"); Enc(sb, Simplify(s.Pts, 1.0), tee); sb.Append('}');
                    }
                    sb.Append("]}");
                }
                sb.Append("]}");
                string status = loop.Count == 0 ? "no hole data" : (loop.Count >= 9 && loop.Count == loop.Max(x => Num(Tag(x.Tags, "ref"))) - loop.Min(x => Num(Tag(x.Tags, "ref"))) + 1) ? "complete" : "partial";
                if (status == "complete") nFull++; else if (status == "partial") nPart++; else nNone++;
                rep.AppendLine(string.Format("\"{0}\",{1},{2},{3},{4}", name.Replace("\"", "'"), loop.Count, parKnown, greenShape, status));
            }
        }
        sb.Append("]}");
        File.WriteAllText(outPath, sb.ToString(), new UTF8Encoding(false));
        File.WriteAllText(reportPath, rep.ToString(), new UTF8Encoding(false));
        log.AppendLine(string.Format("complete: {0}, partial: {1}, no hole data: {2}, size: {3:F1} MB", nFull, nPart, nNone, sb.Length / 1048576.0));
        return log.ToString();
    }

    /** Splits holes into playable loops. 27- and 36-hole clubs reuse numbers 1-9 for each nine, so a loop
        follows each hole's green to the nearest next-numbered tee. */
    static List<List<Feat>> Loops(List<Feat> holes) {
        var res = new List<List<Feat>>(); if (holes.Count == 0) return res;
        var byRef = holes.GroupBy(h => Num(Tag(h.Tags, "ref"))).ToDictionary(g => g.Key, g => g.ToList());
        if (byRef.Values.All(l => l.Count == 1)) { res.Add(holes.ToList()); return res; }
        // How many loops the club has: how often a typical hole number repeats. A stray duplicate
        // (one hole drawn twice) does not make an 18-hole course into two loops.
        var counts = byRef.Values.Select(l => l.Count).OrderBy(x => x).ToList();
        int k = counts[counts.Count / 2];
        var chains = new List<List<Feat>>();
        for (int i = 0; i < k; i++) chains.Add(new List<Feat>());
        foreach (var n in byRef.Keys.OrderBy(x => x)) {
            var cand = byRef[n].ToList();
            // Give each loop the candidate whose tee is nearest its last green, closest pairs first.
            var pairs = new List<Tuple<double, int, Feat>>();
            for (int i = 0; i < k; i++) foreach (var h in cand) {
                var last = chains[i].LastOrDefault();
                double d = last == null ? 0 : M(h.Pts[0], last.Pts[last.Pts.Count - 1]);
                pairs.Add(Tuple.Create(d, i, h));
            }
            var takenChain = new HashSet<int>(); var takenHole = new HashSet<Feat>();
            foreach (var p in pairs.OrderBy(p => p.Item1)) {
                if (takenChain.Contains(p.Item2) || takenHole.Contains(p.Item3)) continue;
                if (chains[p.Item2].Count > 0 && p.Item1 > 1200) continue;
                chains[p.Item2].Add(p.Item3); takenChain.Add(p.Item2); takenHole.Add(p.Item3);
            }
        }
        foreach (var c in chains) if (c.Count >= 3 || k == 1) res.Add(c);
        return res.OrderBy(l => Num(Tag(l[0].Tags, "ref"))).ThenByDescending(l => l.Count).ToList();
    }
}
