package fr.paul.grad;

import org.bukkit.BanList;
import org.bukkit.Material;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.block.Block;
import org.bukkit.block.CommandBlock;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.server.TabCompleteEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.stream.Collectors;

public class GradPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {

    private static final String DEFAULT_PLAYER_GRADE = "joueur";
    private static final String DEFAULT_ADMIN_GRADE = "admin";

    private final Map<String, Grade> grades = new HashMap<>();
    private final Map<UUID, LinkedHashSet<String>> playerGrades = new HashMap<>();
    private final Map<UUID, Map<String, Long>> temporaryGrades = new HashMap<>();
    private final Map<String, Preset> presets = new HashMap<>();
    private final Map<UUID, Set<String>> playerGhosts = new HashMap<>();
    private final Map<UUID, Set<String>> adminGhosts = new HashMap<>();
    private final Map<String, Long> tempBans = new HashMap<>();
    private final Map<String, Long> tempIpBans = new HashMap<>();
    private final Map<String, UUID> commandBlockOwners = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadData();
        ensureConfigDefaults();
        ensureDefaultGrades();
        Bukkit.getPluginManager().registerEvents(this, this);
        register("grad"); register("gradelist"); register("gradorder"); register("gradeghost"); register("gradeunghost");
        Bukkit.getScheduler().runTaskTimer(this, this::tickMaintenance, 20L, 20L);
        tickMaintenance();
        getLogger().info("GradSystem 1.8.0 actif.");
    }

    @Override public void onDisable() { saveData(); }

    private void register(String name) {
        PluginCommand cmd = getCommand(name);
        if (cmd != null) { cmd.setExecutor(this); cmd.setTabCompleter(this); }
    }

    private void tickMaintenance() {
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (Iterator<Map.Entry<UUID, Map<String, Long>>> it = temporaryGrades.entrySet().iterator(); it.hasNext();) {
            Map.Entry<UUID, Map<String, Long>> e = it.next();
            UUID uuid = e.getKey();
            Map<String, Long> m = e.getValue();
            for (Iterator<Map.Entry<String, Long>> it2 = m.entrySet().iterator(); it2.hasNext();) {
                Map.Entry<String, Long> ge = it2.next();
                if (ge.getValue() > 0 && ge.getValue() <= now) {
                    LinkedHashSet<String> set = playerGrades.get(uuid);
                    if (set != null) set.remove(ge.getKey());
                    it2.remove(); changed = true;
                    Player p = Bukkit.getPlayer(uuid);
                    if (p != null) p.sendMessage("§cTon grade §f" + ge.getKey() + " §ca expiré.");
                }
            }
            if (m.isEmpty()) it.remove();
            ensureAtLeastDefaultGrade(uuid);
        }
        for (Iterator<Map.Entry<String, Long>> it = tempBans.entrySet().iterator(); it.hasNext();) {
            Map.Entry<String, Long> e = it.next();
            if (e.getValue() > 0 && e.getValue() <= now) { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "pardon " + e.getKey()); it.remove(); changed = true; }
        }
        for (Iterator<Map.Entry<String, Long>> it = tempIpBans.entrySet().iterator(); it.hasNext();) {
            Map.Entry<String, Long> e = it.next();
            if (e.getValue() > 0 && e.getValue() <= now) { Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "pardon-ip " + e.getKey()); it.remove(); changed = true; }
        }
        for (Player p : Bukkit.getOnlinePlayers()) { ensureAtLeastDefaultGrade(p.getUniqueId()); syncOpStatus(p); updateTabName(p); p.updateCommands(); }
        if (changed) saveData();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName().toLowerCase(Locale.ROOT);
        if (cmd.equals("gradelist")) { if (!canUseGradelist(sender)) sender.sendMessage("§cTu n'as pas la permission."); else handleGradeListView(sender, args); return true; }
        if (cmd.equals("gradorder")) { if (!(sender instanceof Player p)) sender.sendMessage("§cSeul un joueur peut utiliser cette commande."); else if (!canUseGradorder(p)) p.sendMessage("§cTu n'as pas la permission."); else handleGradOrder(p, args); return true; }
        if (cmd.equals("gradeghost")) { if (!(sender instanceof Player p)) sender.sendMessage("§cSeul un joueur peut utiliser cette commande."); else handlePlayerGhost(p, args, true); return true; }
        if (cmd.equals("gradeunghost")) { if (!(sender instanceof Player p)) sender.sendMessage("§cSeul un joueur peut utiliser cette commande."); else handlePlayerGhost(p, args, false); return true; }
        if (!sender.hasPermission("grad.admin")) { sender.sendMessage("§cTu n'as pas la permission."); return true; }
        if (args.length == 0) { sendHelp(sender); return true; }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "create" -> handleCreate(sender,args); case "delete" -> handleDelete(sender,args); case "rename" -> handleRename(sender,args); case "color" -> handleColor(sender,args);
            case "list" -> handleList(sender,args); case "infoplayer" -> handleInfoPlayer(sender,args); case "audit" -> handleAudit(sender,args); case "history" -> handleHistory(sender,args); case "add" -> handleAdd(sender,args); case "remove" -> handleRemove(sender,args);
            case "ghost" -> handleAdminGhost(sender,args,true); case "unghost" -> handleAdminGhost(sender,args,false);
            case "permit" -> handlePermit(sender,args); case "unpermit" -> handleUnpermit(sender,args); case "preset" -> handlePreset(sender,args);
            case "ban" -> handleBan(sender,args,false,false); case "tempban" -> handleTempBan(sender,args,false); case "banip" -> handleBan(sender,args,true,false); case "tempbanip" -> handleTempBan(sender,args,true); case "kick" -> handleKick(sender,args);
            default -> sendHelp(sender);
        }
        return true;
    }

    private void handleCreate(CommandSender s,String[] a){ if(a.length<4){s.sendMessage("§eUsage: /grad create <grade> <couleur> <true|false>");return;} String g=normGrade(a[1]); if(grades.containsKey(g)){s.sendMessage("§cCe grade existe déjà.");return;} ChatColor c=parseColor(a[2]); if(c==null){s.sendMessage("§cCouleur invalide.");return;} boolean can=Boolean.parseBoolean(a[3]); grades.put(g,new Grade(g,c,can)); saveData(); s.sendMessage("§aGrade créé : "+grades.get(g).colored()); }
    private void handleDelete(CommandSender s,String[] a){ if(a.length<2){s.sendMessage("§eUsage: /grad delete <grade>");return;} String g=normGrade(a[1]); if(!grades.containsKey(g)){s.sendMessage("§cGrade introuvable.");return;} if(isProtected(g)){s.sendMessage("§cTu ne peux pas supprimer ce grade.");return;} grades.remove(g); playerGrades.values().forEach(set->{set.remove(g); if(set.isEmpty())set.add(DEFAULT_PLAYER_GRADE);}); temporaryGrades.values().forEach(m->m.remove(g)); playerGhosts.values().forEach(m->m.remove(g)); adminGhosts.values().forEach(m->m.remove(g)); saveData(); refreshAll(); s.sendMessage("§aGrade supprimé."); }
    private void handleRename(CommandSender s,String[] a){ if(a.length<3){s.sendMessage("§eUsage: /grad rename <ancien> <nouveau>");return;} String old=normGrade(a[1]), ne=normGrade(a[2]); if(isProtected(old)){s.sendMessage("§cTu ne peux pas renommer ce grade.");return;} if(!grades.containsKey(old)||grades.containsKey(ne)){s.sendMessage("§cAncien introuvable ou nouveau déjà existant.");return;} Grade ng=grades.get(old).copy(ne); grades.remove(old); grades.put(ne,ng); for(LinkedHashSet<String> set:playerGrades.values()){ if(set.contains(old)){List<String> l=new ArrayList<>(set);set.clear(); for(String x:l)set.add(x.equals(old)?ne:x);} } saveData(); refreshAll(); s.sendMessage("§aGrade renommé."); }
    private void handleColor(CommandSender s,String[] a){ if(a.length<3){s.sendMessage("§eUsage: /grad color <grade> <couleur>");return;} Grade g=grades.get(normGrade(a[1])); ChatColor c=parseColor(a[2]); if(g==null||c==null){s.sendMessage("§cGrade ou couleur invalide.");return;} g.color=c; saveData(); refreshAll(); s.sendMessage("§aCouleur modifiée."); }
    private void handleList(CommandSender s,String[] a){ if(a.length==1) sendGradeList(s); else sendSingleGradeInfo(s,a[1]); }
    private void handleGradeListView(CommandSender s,String[] a){ if(a.length==0) sendGradeList(s); else sendSingleGradeInfo(s,a[0]); }
    private void handleInfoPlayer(CommandSender s,String[] a){ if(a.length<2){s.sendMessage("§eUsage: /grad infoplayer <joueur>");return;} for(OfflinePlayer t:resolveOffline(a[1],s)){ UUID u=t.getUniqueId(); LinkedHashSet<String> set=playerGrades.get(u); s.sendMessage("§6Grades de "+name(t)+" :"); if(set==null||set.isEmpty()) s.sendMessage("§7- aucun"); else for(String g:set){ Long exp=temporaryGrades.getOrDefault(u,Map.of()).get(g); String rest=exp==null?" §8(permanent)":" §8(expire dans "+formatDuration(exp-System.currentTimeMillis())+")"; Grade gr=grades.get(g); s.sendMessage("§7- "+(gr==null?g:gr.colored())+rest); } } }

    private void handleAudit(CommandSender s,String[] a){ if(a.length<2){s.sendMessage("§eUsage: /grad audit <joueur>");return;} for(OfflinePlayer t:resolveOffline(a[1],s)){ UUID u=t.getUniqueId(); LinkedHashSet<String> set=playerGrades.getOrDefault(u,new LinkedHashSet<>()); s.sendMessage("§8--- §eAudit de "+name(t)+" §8---"); if(set.isEmpty()){s.sendMessage("§7Aucun grade.");continue;} for(String gn:set){Grade g=grades.get(gn); if(g==null){s.sendMessage("§7- "+gn+" §8(inconnu)");continue;} s.sendMessage("§6"+g.display()+" §8| §7allowAll="+g.allowAll+" allowRead="+g.allowRead+" canGhost="+g.canGhost); s.sendMessage(" §aAllow: "+g.allowed); s.sendMessage(" §cDeny: "+g.denied); s.sendMessage(" §aAllowExact: "+g.allowedExact); s.sendMessage(" §cDenyExact: "+g.deniedExact); s.sendMessage(" §aAllowPlugin: "+g.allowedPlugins+" §cDenyPlugin: "+g.deniedPlugins); s.sendMessage(" §aAllowDatapack: "+g.allowedDatapacks+" §cDenyDatapack: "+g.deniedDatapacks); } } }

    private void handleHistory(CommandSender s,String[] a){ if(a.length<2){s.sendMessage("§eUsage: /grad history <joueur>");return;} String target=a[1].toLowerCase(Locale.ROOT); File f=new File(getDataFolder(),"logs/history.txt"); if(!f.exists()){s.sendMessage("§eAucun historique.");return;} try{List<String> lines=java.nio.file.Files.readAllLines(f.toPath()); s.sendMessage("§8--- §eHistorique "+a[1]+" §8---"); int shown=0; for(int i=lines.size()-1;i>=0&&shown<15;i--){String line=lines.get(i); if(line.toLowerCase(Locale.ROOT).contains(target)){s.sendMessage("§7"+line);shown++;}} if(shown==0)s.sendMessage("§eAucune ligne trouvée.");}catch(IOException ex){s.sendMessage("§cImpossible de lire l'historique.");} }

    private void handleAdd(CommandSender s,String[] a){ if(a.length<3){s.sendMessage("§eUsage: /grad add <joueur|selecteur> <grade> [durée]");return;} String g=normGrade(a[2]); if(!grades.containsKey(g)){s.sendMessage("§cGrade introuvable.");return;} Long exp=null; if(a.length>=4){ if(a[3].equalsIgnoreCase("permanent")||a[3].equalsIgnoreCase("forever")) exp=null; else {Long d=parseDuration(a[3]); if(d==null){s.sendMessage("§cDurée invalide.");return;} exp=System.currentTimeMillis()+d;} } for(Player p:resolvePlayers(a[1],s)){ playerGrades.computeIfAbsent(p.getUniqueId(),k->new LinkedHashSet<>()).add(g); if(exp!=null) temporaryGrades.computeIfAbsent(p.getUniqueId(),k->new HashMap<>()).put(g,exp); else temporaryGrades.getOrDefault(p.getUniqueId(),new HashMap<>()).remove(g); ensureAtLeastDefaultGrade(p.getUniqueId()); syncOpStatus(p); updateTabName(p); p.updateCommands(); staffLog(s,"a ajouté le grade "+g+" à "+p.getName()); addHistory(p.getName(),"grade "+g+" ajouté par "+senderPlain(s)); } saveData(); }
    private void handleRemove(CommandSender s,String[] a){ if(a.length<3){s.sendMessage("§eUsage: /grad remove <joueur|selecteur> <grade>");return;} String g=normGrade(a[2]); for(Player p:resolvePlayers(a[1],s)){ LinkedHashSet<String> set=playerGrades.get(p.getUniqueId()); if(set!=null){set.remove(g); if(set.isEmpty())set.add(DEFAULT_PLAYER_GRADE);} Map<String,Long> m=temporaryGrades.get(p.getUniqueId()); if(m!=null)m.remove(g); ensureAtLeastDefaultGrade(p.getUniqueId()); syncOpStatus(p); updateTabName(p); p.updateCommands(); staffLog(s,"a retiré le grade "+g+" à "+p.getName()); addHistory(p.getName(),"grade "+g+" retiré par "+senderPlain(s)); } saveData(); }

    private void handleAdminGhost(CommandSender s,String[] a,boolean ghost){ if(a.length<3){s.sendMessage("§eUsage: /grad "+(ghost?"ghost":"unghost")+" <joueur|selecteur> <grade>");return;} String g=normGrade(a[2]); for(Player p:resolvePlayers(a[1],s)){ if(!hasGrade(p,g)){s.sendMessage("§e"+p.getName()+" n'a pas ce grade.");continue;} Set<String> set=adminGhosts.computeIfAbsent(p.getUniqueId(),k->new HashSet<>()); if(ghost)set.add(g); else set.remove(g); updateTabName(p); staffLog(s,(ghost?"a masqué":"a réaffiché")+" le grade "+g+" de "+p.getName()); addHistory(p.getName(),"grade "+g+" "+(ghost?"ghost":"unghost")+" par "+senderPlain(s)); } saveData(); }
    private void handlePlayerGhost(Player p,String[] a,boolean ghost){ if(a.length<1){p.sendMessage("§eUsage: /"+(ghost?"gradeghost":"gradeunghost")+" <grade>");return;} String g=normGrade(a[0]); Grade gr=grades.get(g); if(gr==null||!hasGrade(p,g)){p.sendMessage("§cTu n'as pas ce grade.");return;} if(g.equals(DEFAULT_PLAYER_GRADE)||!gr.canGhost){p.sendMessage("§cCe grade ne peut pas être masqué par toi.");return;} if(adminGhosts.getOrDefault(p.getUniqueId(),Set.of()).contains(g)){p.sendMessage("§cCe grade a été masqué par un admin.");return;} Set<String> set=playerGhosts.computeIfAbsent(p.getUniqueId(),k->new HashSet<>()); if(ghost)set.add(g); else set.remove(g); updateTabName(p); saveData(); p.sendMessage(ghost?"§aGrade masqué.":"§aGrade réaffiché."); }

    private void handlePermit(CommandSender s,String[] a){ if(a.length<3){s.sendMessage("§eUsage: /grad permit <grade|*[no:x]|*[only:x]> <règle>");return;} String target=a[1]; String rule=join(a,2); List<Grade> targets=resolveGradeTargets(target); if(targets.isEmpty()){s.sendMessage("§cGrade introuvable : "+target);return;} for(Grade g:targets) addRule(g,rule,s); saveData(); }
    private void handleUnpermit(CommandSender s,String[] a){ if(a.length<3){s.sendMessage("§eUsage: /grad unpermit <grade> <règle>");return;} Grade g=grades.get(normGrade(a[1])); if(g==null){s.sendMessage("§cGrade introuvable.");return;} removeRule(g,join(a,2)); saveData(); s.sendMessage("§aRègle retirée si elle existait."); }
    private void handlePreset(CommandSender s,String[] a){ if(a.length<3){s.sendMessage("§eUsage: /grad preset create|permit|apply ...");return;} String sub=a[1].toLowerCase(Locale.ROOT), p=normGrade(a[2]); if(sub.equals("create")){presets.putIfAbsent(p,new Preset(p));saveData();s.sendMessage("§aPreset créé.");return;} if(sub.equals("permit")){ if(a.length<4){s.sendMessage("§eUsage: /grad preset permit <preset> <règle>");return;} Preset pr=presets.computeIfAbsent(p, Preset::new); pr.rules.add(join(a,3)); saveData(); s.sendMessage("§aRègle ajoutée au preset."); return;} if(sub.equals("apply")){ if(a.length<4){s.sendMessage("§eUsage: /grad preset apply <preset> <grade>");return;} Preset pr=presets.get(p); Grade g=grades.get(normGrade(a[3])); if(pr==null||g==null){s.sendMessage("§cPreset ou grade introuvable.");return;} for(String r:pr.rules)addRule(g,r,s); saveData(); s.sendMessage("§aPreset appliqué."); } }

    @SuppressWarnings("deprecation")
    private void handleBan(CommandSender s,String[] a,boolean ip,boolean silent){ if(a.length<3){s.sendMessage("§eUsage: /grad "+(ip?"banip":"ban")+" <joueur|ip> <raison>");return;} String target=a[1]; String reason=join(a,2); Bukkit.dispatchCommand(Bukkit.getConsoleSender(), (ip?"ban-ip ":"ban ")+target+" "+reason); staffLog(s,(ip?"a banni l'IP de ":"a banni ")+target+" pour : "+reason); addHistory(target,(ip?"banip":"ban")+" par "+senderPlain(s)+" : "+reason); }
    private void handleTempBan(CommandSender s,String[] a,boolean ip){ if(a.length<4){s.sendMessage("§eUsage: /grad "+(ip?"tempbanip":"tempban")+" <joueur|ip> <durée> <raison>");return;} Long d=parseDuration(a[2]); if(d==null){s.sendMessage("§cDurée invalide. Exemples : 10s, 30m, 12h, 7d");return;} String target=a[1]; String key=ip?target.toLowerCase(Locale.ROOT):target.toLowerCase(Locale.ROOT); String reason=join(a,3); long exp=System.currentTimeMillis()+d; String msg=reason+" (expire dans "+a[2]+")"; Bukkit.dispatchCommand(Bukkit.getConsoleSender(), (ip?"ban-ip ":"ban ")+target+" "+msg); if(ip)tempIpBans.put(key,exp); else tempBans.put(key,exp); saveData(); staffLog(s,(ip?"a tempban IP ":"a tempban ")+target+" pour "+a[2]+" : "+reason); addHistory(target,(ip?"tempbanip":"tempban")+" par "+senderPlain(s)+" durée "+a[2]+" : "+reason); }
    private void handleKick(CommandSender s,String[] a){ if(a.length<3){s.sendMessage("§eUsage: /grad kick <joueur> <raison>");return;} String reason=join(a,2); for(Player p:resolvePlayers(a[1],s)){p.kickPlayer("Vous avez été kick de ce serveur\nPar : "+senderDisplay(s)+"\nRaison : "+reason); staffLog(s,"a kick "+p.getName()+" pour : "+reason);} }

    private List<Grade> resolveGradeTargets(String raw){ raw=raw.toLowerCase(Locale.ROOT); if(raw.equals("*"))return new ArrayList<>(grades.values()); if(raw.startsWith("*[no:")&&raw.endsWith("]")){Set<String> ex=Arrays.stream(raw.substring(5,raw.length()-1).split(",")).map(this::normGrade).collect(Collectors.toSet()); return grades.values().stream().filter(g->!ex.contains(g.name)).collect(Collectors.toList());} if(raw.startsWith("*[only:")&&raw.endsWith("]")){Set<String> only=Arrays.stream(raw.substring(7,raw.length()-1).split(",")).map(this::normGrade).collect(Collectors.toSet()); return grades.values().stream().filter(g->only.contains(g.name)).collect(Collectors.toList());} Grade g=grades.get(normGrade(raw)); return g==null?List.of():List.of(g); }
    private void addRule(Grade g,String rule,CommandSender s){ String r=rule.trim(); String l=r.toLowerCase(Locale.ROOT); if(l.equals("allow:*")){g.allowAll=true;s.sendMessage("§aallow:* -> "+g.name);return;} if(l.equals("allowread:true")){g.allowRead=true;s.sendMessage("§aallowread true -> "+g.name);return;} if(l.equals("allowread:false")){g.allowRead=false;s.sendMessage("§aallowread false -> "+g.name);return;} if(l.startsWith("allowexact:"))g.allowedExact.add(normRule(r.substring(11))); else if(l.startsWith("denyexact:"))g.deniedExact.add(normRule(r.substring(10))); else if(l.startsWith("allow:"))g.allowed.add(normRule(r.substring(6))); else if(l.startsWith("deny:"))g.denied.add(normRule(r.substring(5))); else if(l.startsWith("denyplugin:"))g.deniedPlugins.add(normGrade(r.substring(11))); else if(l.startsWith("allowplugin:"))g.allowedPlugins.add(normGrade(r.substring(12))); else if(l.startsWith("denydatapack:"))g.deniedDatapacks.add(normGrade(r.substring(13))); else if(l.startsWith("allowdatapack:"))g.allowedDatapacks.add(normGrade(r.substring(14))); else {s.sendMessage("§cRègle invalide : "+rule);return;} s.sendMessage("§aRègle ajoutée à "+g.name); }
    private void removeRule(Grade g,String rule){String r=rule.trim(),l=r.toLowerCase(Locale.ROOT); if(l.equals("allow:*"))g.allowAll=false; else if(l.startsWith("allowexact:"))g.allowedExact.remove(normRule(r.substring(11))); else if(l.startsWith("denyexact:"))g.deniedExact.remove(normRule(r.substring(10))); else if(l.startsWith("allow:"))g.allowed.remove(normRule(r.substring(6))); else if(l.startsWith("deny:"))g.denied.remove(normRule(r.substring(5))); else if(l.startsWith("denyplugin:"))g.deniedPlugins.remove(normGrade(r.substring(11))); else if(l.startsWith("allowplugin:"))g.allowedPlugins.remove(normGrade(r.substring(12))); else if(l.startsWith("denydatapack:"))g.deniedDatapacks.remove(normGrade(r.substring(13))); else if(l.startsWith("allowdatapack:"))g.allowedDatapacks.remove(normGrade(r.substring(14))); else if(l.equals("allowread:true")||l.equals("allowread:false"))g.allowRead=false;}

    @EventHandler public void onJoin(PlayerJoinEvent e){ensureAtLeastDefaultGrade(e.getPlayer().getUniqueId());syncOpStatus(e.getPlayer());updateTabName(e.getPlayer());e.getPlayer().updateCommands();}
    @EventHandler public void onLogin(PlayerLoginEvent e){ String name=e.getPlayer().getName().toLowerCase(Locale.ROOT); Long exp=tempBans.get(name); if(exp!=null){ if(exp<=System.currentTimeMillis()){tempBans.remove(name); Bukkit.dispatchCommand(Bukkit.getConsoleSender(),"pardon "+e.getPlayer().getName()); saveData();} else e.disallow(PlayerLoginEvent.Result.KICK_BANNED,"Vous êtes banni temporairement. Temps restant : "+formatDuration(exp-System.currentTimeMillis())); } }
    @SuppressWarnings("deprecation") @EventHandler public void onChat(AsyncPlayerChatEvent e){String p=prefix(e.getPlayer()); if(!p.isEmpty()) e.setFormat(p+e.getPlayer().getName()+" §7: §f"+e.getMessage());}
    @EventHandler public void onCommandPreprocess(PlayerCommandPreprocessEvent e){ String raw=normFull(e.getMessage()); if(raw.startsWith("/grad ")||raw.equals("/grad")||raw.startsWith("/gradelist")||raw.startsWith("/gradorder")||raw.startsWith("/gradeghost")||raw.startsWith("/gradeunghost"))return; if(!checkCommandAllowed(e.getPlayer(),raw,true,"chat")){e.setCancelled(true);return;} temporarilyElevateIfNeeded(e.getPlayer()); maybeStaffLogCommand(e.getPlayer(),raw); }
    @EventHandler public void onGameMode(PlayerGameModeChangeEvent e){ if(!isGamemodeAllowed(e.getPlayer(),e.getNewGameMode())){e.setCancelled(true);e.getPlayer().sendMessage("§cTu n'as pas accès à ce mode de jeu.");} else staffLog(e.getPlayer(),"est passé en "+e.getNewGameMode().name().toLowerCase(Locale.ROOT)+" avec F3+F4"); }
    @EventHandler public void onCommandSend(PlayerCommandSendEvent e){ if(hasGrade(e.getPlayer(),DEFAULT_ADMIN_GRADE))return; e.getCommands().removeIf(c -> !isRootAllowed(e.getPlayer(),"/"+c)); }
    @EventHandler public void onTabComplete(TabCompleteEvent e){ if(!(e.getSender() instanceof Player p)||!e.getBuffer().startsWith("/"))return; String lower=e.getBuffer().toLowerCase(Locale.ROOT); if(lower.equals("/grad ")||lower.equals("/grad"))return; if(!lower.contains(" ")){String typed=lower.substring(1); List<String> res=Bukkit.getCommandMap().getKnownCommands().keySet().stream().filter(c->c.toLowerCase(Locale.ROOT).startsWith(typed)&&isRootAllowed(p,"/"+c)).sorted().distinct().collect(Collectors.toList()); e.setCompletions(res);} }
    @EventHandler public void onBlockPlace(BlockPlaceEvent e){ if(isCommandBlock(e.getBlock().getType())) commandBlockOwners.put(blockKey(e.getBlock()), e.getPlayer().getUniqueId()); }
    @EventHandler public void onServerCommand(ServerCommandEvent e){ if(!(e.getSender() instanceof BlockCommandSender bcs))return; Block block=bcs.getBlock(); UUID owner=commandBlockOwners.get(blockKey(block)); Player ownerPlayer=owner==null?null:Bukkit.getPlayer(owner); if(ownerPlayer==null){ e.setCancelled(true); clearCommandBlock(block); writeStaffLog("Command block sans propriétaire bloqué : /"+e.getCommand()); return; } String raw=normFull(e.getCommand()); if(!checkCommandAllowed(ownerPlayer,raw,false,"commandblock")){ e.setCancelled(true); clearCommandBlock(block); staffLog(ownerPlayer,"a essayé de mettre une commande interdite dans un command block : "+raw); } else staffLog(ownerPlayer,"a mis dans un command block : "+raw); }

    private boolean isRootAllowed(Player p,String root){ if(root.equals("/grad"))return p.hasPermission("grad.admin"); if(root.equals("/gradelist"))return canUseGradelist(p); if(root.equals("/gradorder"))return canUseGradorder(p); if(root.equals("/gradeghost")||root.equals("/gradeunghost"))return true; return evaluateAccess(p,root).allowed; }
    private AccessResult evaluateAccess(Player p,String rawInput){ LinkedHashSet<String> set=playerGrades.get(p.getUniqueId()); if(set==null||set.isEmpty())return new AccessResult(false,false); String raw=normFull(rawInput); boolean allowExact=false,denyExact=false,allowAll=false; int ba=-1,bd=-1; boolean allowPlugin=false,denyPlugin=false,allowDp=false,denyDp=false; String plugin=detectPlugin(raw), dp=detectDatapack(raw); for(String gn:set){Grade g=grades.get(gn); if(g==null)continue; if(g.allowedExact.contains(raw))allowExact=true; if(g.deniedExact.contains(raw))denyExact=true; ba=Math.max(ba,longest(raw,g.allowed)); bd=Math.max(bd,longest(raw,g.denied)); if(plugin!=null){if(g.allowedPlugins.contains(plugin))allowPlugin=true;if(g.deniedPlugins.contains(plugin))denyPlugin=true;} if(dp!=null){if(g.allowedDatapacks.contains(dp))allowDp=true;if(g.deniedDatapacks.contains(dp))denyDp=true;} if(g.allowAll)allowAll=true; } if(allowExact)return new AccessResult(true,true); if(denyExact)return new AccessResult(true,false); if(ba>=0||bd>=0){ if(ba>bd)return new AccessResult(true,true); if(bd>ba)return new AccessResult(true,false); return new AccessResult(true,ba>=0);} if(allowPlugin)return new AccessResult(true,true); if(denyPlugin)return new AccessResult(true,false); if(allowDp)return new AccessResult(true,true); if(denyDp)return new AccessResult(true,false); if(allowAll)return new AccessResult(true,true); return new AccessResult(true,false); }

    private String detectPlugin(String raw){ String root=raw.split("\\s+")[0].substring(1).toLowerCase(Locale.ROOT); if(root.contains(":"))return normGrade(root.split(":")[0]); for(Plugin pl:Bukkit.getPluginManager().getPlugins()){String n=normGrade(pl.getName()); if(root.equals(n)||root.startsWith(n))return n;} if(root.startsWith("//"))return "worldedit"; return null; }
    private String detectDatapack(String raw){ if(!raw.startsWith("/function "))return null; String[] p=raw.split("\\s+"); if(p.length<2||!p[1].contains(":"))return null; return normGrade(p[1].split(":")[0]); }

    private void sendGradeList(CommandSender s){s.sendMessage("§6Grades disponibles :"); grades.values().stream().sorted(Comparator.comparing(g->g.name)).forEach(g->s.sendMessage("§7- "+g.colored()+" §8ghostable="+g.canGhost));}
    private void sendSingleGradeInfo(CommandSender s,String raw){ Grade g=grades.get(normGrade(raw)); if(g==null){s.sendMessage("§cGrade introuvable.");return;} s.sendMessage("§8--- §e"+g.colored()+" §8---"); s.sendMessage("§7allowAll: "+g.allowAll+" | canGhost: "+g.canGhost+" | allowRead: "+g.allowRead); s.sendMessage("§aAllow: "+g.allowed); s.sendMessage("§cDeny: "+g.denied); s.sendMessage("§aAllowExact: "+g.allowedExact); s.sendMessage("§cDenyExact: "+g.deniedExact); s.sendMessage("§aAllowPlugin: "+g.allowedPlugins); s.sendMessage("§cDenyPlugin: "+g.deniedPlugins); s.sendMessage("§aAllowDatapack: "+g.allowedDatapacks); s.sendMessage("§cDenyDatapack: "+g.deniedDatapacks); s.sendMessage("§7Joueurs: "+String.join(", ",getPlayersWithGrade(g.name))); }
    private void sendHelp(CommandSender s){s.sendMessage("§6/grad create/delete/rename/color/list/infoplayer/audit/history/add/remove/ghost/unghost/permit/unpermit/preset/ban/tempban/banip/tempbanip/kick");}

    @Override public List<String> onTabComplete(CommandSender s,Command c,String a,String[] args){ String cmd=c.getName().toLowerCase(Locale.ROOT); if(cmd.equals("gradelist")){return args.length==1?filter(args[0],new ArrayList<>(grades.keySet())):List.of();} if(cmd.equals("gradorder")&&s instanceof Player p){return filter(args.length==0?"":args[args.length-1],getOrderable(p));} if(cmd.equals("gradeghost")||cmd.equals("gradeunghost")){ if(s instanceof Player p)return filter(args.length==1?args[0]:"",new ArrayList<>(playerGrades.getOrDefault(p.getUniqueId(),new LinkedHashSet<>()))); return List.of();} if(!s.hasPermission("grad.admin"))return List.of(); if(args.length==1)return filter(args[0],List.of("create","delete","rename","color","list","infoplayer","audit","history","add","remove","ghost","unghost","permit","unpermit","preset","ban","tempban","banip","tempbanip","kick")); if(args.length==2){String sub=args[0].toLowerCase(Locale.ROOT); if(List.of("add","remove","ghost","unghost","infoplayer","audit","history","ban","tempban","banip","tempbanip","kick").contains(sub))return filter(args[1],playerSelectors()); if(List.of("delete","rename","color","list","permit","unpermit").contains(sub))return filter(args[1],new ArrayList<>(grades.keySet()));} if(args.length==3){String sub=args[0].toLowerCase(Locale.ROOT); if(List.of("add","remove","ghost","unghost").contains(sub))return filter(args[2],new ArrayList<>(grades.keySet())); if(List.of("create","color").contains(sub))return filter(args[2],colors()); if(List.of("permit","unpermit").contains(sub))return filter(args[2],ruleSuggestions()); if(sub.equals("preset"))return filter(args[2],new ArrayList<>(presets.keySet()));} return List.of(); }

    private List<String> playerSelectors(){List<String> l=new ArrayList<>(List.of("@s","@p","@a","@r","@a[name=Pseudo]")); Bukkit.getOnlinePlayers().forEach(p->l.add(p.getName())); return l;}
    private List<String> colors(){return List.of("BLACK","DARK_BLUE","DARK_GREEN","DARK_AQUA","DARK_RED","DARK_PURPLE","GOLD","GRAY","DARK_GRAY","BLUE","GREEN","AQUA","RED","LIGHT_PURPLE","YELLOW","WHITE");}
    private List<String> ruleSuggestions(){return List.of("allow:*","allow:/login","allow:/register","allow:/execute","deny:/stop","deny:/op","deny:/deop","allowplugin:worldedit","denyplugin:worldedit","allowdatapack:terralith","denydatapack:terralith","allowread:true","allowread:false","allowexact:/kill @e[type=zombie]","denyexact:/kill @e[type=item]");}

    private void updateTabName(Player p){String pref=prefix(p); p.setPlayerListName(pref+p.getName()); updateNameTag(p,pref);}
    private String prefix(Player p){List<Grade> ds=displayGrades(p); if(ds.isEmpty())return ""; StringBuilder sb=new StringBuilder(); for(Grade g:ds)sb.append(g.color).append("[").append(g.display()).append("]"); return sb.append(ChatColor.RESET).append(" ").toString();}
    private List<Grade> displayGrades(Player p){LinkedHashSet<String> set=playerGrades.get(p.getUniqueId()); if(set==null||set.isEmpty())return List.of(); boolean only=set.size()==1&&set.contains(DEFAULT_PLAYER_GRADE); List<Grade> out=new ArrayList<>(); Set<String> pg=playerGhosts.getOrDefault(p.getUniqueId(),Set.of()), ag=adminGhosts.getOrDefault(p.getUniqueId(),Set.of()); for(String gn:set){Grade g=grades.get(gn); if(g==null)continue; if(!only&&gn.equals(DEFAULT_PLAYER_GRADE))continue; if(pg.contains(gn)||ag.contains(gn))continue; out.add(g);} if(out.isEmpty()&&grades.containsKey(DEFAULT_PLAYER_GRADE))out.add(grades.get(DEFAULT_PLAYER_GRADE)); return out;}
    private List<String> getOrderable(Player p){LinkedHashSet<String> set=playerGrades.get(p.getUniqueId()); if(set==null)return List.of(); if(set.size()==1&&set.contains(DEFAULT_PLAYER_GRADE))return List.of(DEFAULT_PLAYER_GRADE); return set.stream().filter(g->!g.equals(DEFAULT_PLAYER_GRADE)).collect(Collectors.toList());}
    private void handleGradOrder(Player p,String[] a){List<String> ord=getOrderable(p); if(a.length!=ord.size()){p.sendMessage("§cTu dois mettre : "+String.join(", ",ord));return;} List<String> req=Arrays.stream(a).map(this::normGrade).collect(Collectors.toList()); if(new HashSet<>(req).size()!=req.size()||!new HashSet<>(ord).equals(new HashSet<>(req))){p.sendMessage("§cOrdre invalide.");return;} LinkedHashSet<String> n=new LinkedHashSet<>(req); if(playerGrades.get(p.getUniqueId()).contains(DEFAULT_PLAYER_GRADE)&&n.size()>0)n.add(DEFAULT_PLAYER_GRADE); playerGrades.put(p.getUniqueId(),n); saveData(); updateTabName(p); p.sendMessage("§aOrdre changé.");}

    private void staffLog(CommandSender actor,String action){String msg="§8[§cStaffLog§8] §f"+senderDisplay(actor)+" §7"+action; for(Player p:Bukkit.getOnlinePlayers())if(canReadStaff(p))p.sendMessage(msg); writeStaffLog(ChatColor.stripColor(msg));}
    private void maybeStaffLogCommand(Player p,String raw){ if(raw.startsWith("/gamemode")||raw.startsWith("/tp")||raw.startsWith("/ban")||raw.startsWith("/kick")||raw.startsWith("/op")||raw.startsWith("/deop")) staffLog(p,"a utilisé "+raw); }
    private boolean canReadStaff(Player p){for(String g:playerGrades.getOrDefault(p.getUniqueId(),new LinkedHashSet<>())){Grade gr=grades.get(g); if(gr!=null&&gr.allowRead)return true;} return hasGrade(p,DEFAULT_ADMIN_GRADE);}
    private String senderDisplay(CommandSender s){return s instanceof Player p ? prefix(p)+p.getName() : "Console";}
    private void writeStaffLog(String line){ if(!getConfig().getBoolean("settings.staffLogToFile",true))return; try{File dir=new File(getDataFolder(),"logs"); dir.mkdirs(); File f=new File(dir,"stafflog.txt"); try(FileWriter w=new FileWriter(f,true)){w.write("["+new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())+"] "+line+"\n");}}catch(IOException ignored){} }
    private void addHistory(String target,String action){ try{File dir=new File(getDataFolder(),"logs"); dir.mkdirs(); File f=new File(dir,"history.txt"); try(FileWriter w=new FileWriter(f,true)){w.write("["+new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date())+"] "+target+" : "+action+"\n");}}catch(IOException ignored){} }
    private String senderPlain(CommandSender s){return s instanceof Player p?p.getName():"Console";}

    private boolean isCommandBlock(Material m){return m==Material.COMMAND_BLOCK||m==Material.CHAIN_COMMAND_BLOCK||m==Material.REPEATING_COMMAND_BLOCK;}
    private String blockKey(Block b){return b.getWorld().getName()+":"+b.getX()+":"+b.getY()+":"+b.getZ();}
    private void clearCommandBlock(Block b){ if(b.getState() instanceof CommandBlock cb){cb.setCommand(""); cb.update(true,false);} }
    private void updateNameTag(Player p,String pref){ try{Scoreboard sb=Bukkit.getScoreboardManager().getMainScoreboard(); String tn=("gs_"+p.getUniqueId().toString().replace("-","")).substring(0,16); Team team=sb.getTeam(tn); if(team==null)team=sb.registerNewTeam(tn); team.setPrefix(pref); if(!team.hasEntry(p.getName()))team.addEntry(p.getName()); p.setScoreboard(sb);}catch(Exception ignored){} }

    private void temporarilyElevateIfNeeded(Player p){ if(hasGrade(p,DEFAULT_ADMIN_GRADE)||p.isOp())return; p.setOp(true); Bukkit.getScheduler().runTaskLater(this,()->{if(p.isOnline()&&!hasGrade(p,DEFAULT_ADMIN_GRADE))p.setOp(false);},1L);}
    private void syncOpStatus(Player p){boolean should=hasGrade(p,DEFAULT_ADMIN_GRADE); if(p.isOp()!=should)p.setOp(should);}
    private boolean hasGrade(Player p,String g){return playerGrades.getOrDefault(p.getUniqueId(),new LinkedHashSet<>()).contains(g);}
    private void ensureDefaultGrades(){boolean ch=false; if(!grades.containsKey(DEFAULT_PLAYER_GRADE)){grades.put(DEFAULT_PLAYER_GRADE,new Grade(DEFAULT_PLAYER_GRADE,ChatColor.GRAY,false));ch=true;} if(!grades.containsKey(DEFAULT_ADMIN_GRADE)){Grade a=new Grade(DEFAULT_ADMIN_GRADE,ChatColor.RED,false); a.allowAll=true; a.allowRead=true; grades.put(DEFAULT_ADMIN_GRADE,a);ch=true;} if(ch)saveData();}
    private void ensureAtLeastDefaultGrade(UUID u){LinkedHashSet<String> s=playerGrades.computeIfAbsent(u,k->new LinkedHashSet<>()); if(s.isEmpty()){s.add(DEFAULT_PLAYER_GRADE); saveData();}}
    private void refreshAll(){for(Player p:Bukkit.getOnlinePlayers()){ensureAtLeastDefaultGrade(p.getUniqueId());syncOpStatus(p);updateTabName(p);p.updateCommands();}}
    private boolean canUseGradelist(CommandSender s){return !(s instanceof Player p)||p.hasPermission("grad.admin")||p.hasPermission("grad.view")||evaluateAccess(p,"/gradelist").allowed;}
    private boolean canUseGradorder(Player p){return p.hasPermission("grad.admin")||evaluateAccess(p,"/gradorder").allowed;}
    private boolean isGamemodeAllowed(Player p,GameMode gm){return gm!=null&&evaluateAccess(p,"/gamemode "+gm.name().toLowerCase(Locale.ROOT)).allowed;}
    private String extractGamemode(String raw){String[] p=raw.split("\\s+"); return p.length>=2?p[1]:null;}
    private GameMode parseGameMode(String v){if(v==null)return null; return switch(v.toLowerCase(Locale.ROOT)){case "survival","s","0"->GameMode.SURVIVAL;case "creative","c","1"->GameMode.CREATIVE;case "adventure","a","2"->GameMode.ADVENTURE;case "spectator","sp","3"->GameMode.SPECTATOR;default->null;};}
    private boolean isProtected(String g){return g.equals(DEFAULT_PLAYER_GRADE)||g.equals(DEFAULT_ADMIN_GRADE);}
    private String normGrade(String v){return v.trim().toLowerCase(Locale.ROOT);}
    private String normRule(String v){v=v.trim().toLowerCase(Locale.ROOT); return v.startsWith("/")?v:"/"+v;}
    private String normFull(String v){return normRule(v);}
    private ChatColor parseColor(String s){try{return ChatColor.valueOf(s.toUpperCase(Locale.ROOT));}catch(Exception e){return null;}}
    private String join(String[] a,int st){StringBuilder sb=new StringBuilder(); for(int i=st;i<a.length;i++){if(i>st)sb.append(' '); sb.append(a[i]);} return sb.toString();}
    private boolean checkCommandAllowed(Player player, String rawInput, boolean sendMessage, String source) {
        String raw = normFull(rawInput);

        AccessResult result = evaluateAccess(player, raw);
        if (!result.hasAnyGrade || !result.allowed) {
            if (sendMessage) player.sendMessage("§cTu n'as pas accès à cette commande.");
            if (source != null && source.equalsIgnoreCase("chat")) {
                staffLog(player, "a essayé une commande interdite : " + raw);
            }
            return false;
        }

        String canonical = canonicalVanillaCommand(raw);
        if (!canonical.equals(raw)) {
            AccessResult canonicalResult = evaluateAccess(player, canonical);
            if (!canonicalResult.hasAnyGrade || !canonicalResult.allowed) {
                if (sendMessage) player.sendMessage("§cTu n'as pas accès à cette commande.");
                if (source != null && source.equalsIgnoreCase("chat")) {
                    staffLog(player, "a essayé une commande interdite via namespace : " + raw);
                }
                return false;
            }
        }

        String runCommand = extractExecuteRunCommand(raw);
        if (runCommand != null) {
            if (!checkCommandAllowed(player, runCommand, sendMessage, "execute")) {
                if (source != null && source.equalsIgnoreCase("chat")) {
                    staffLog(player, "a essayé via /execute : " + normFull(runCommand));
                }
                return false;
            }
        }

        return true;
    }

    private String canonicalVanillaCommand(String rawInput) {
        String raw = normFull(rawInput);
        String[] parts = raw.split("\\s+", 2);
        String root = parts[0];
        String rest = parts.length > 1 ? " " + parts[1] : "";

        if (!root.contains(":")) return raw;

        String withoutSlash = root.substring(1);
        String[] split = withoutSlash.split(":", 2);
        if (split.length != 2) return raw;

        String namespace = split[0].toLowerCase(Locale.ROOT);
        String command = split[1].toLowerCase(Locale.ROOT);

        if (namespace.equals("minecraft") || namespace.equals("bukkit") || namespace.equals("spigot") || namespace.equals("paper")) {
            return "/" + command + rest;
        }

        return raw;
    }

    private String extractExecuteRunCommand(String rawInput) {
        String raw = normFull(rawInput);
        String canonical = canonicalVanillaCommand(raw);
        if (!canonical.startsWith("/execute ")) return null;

        String[] parts = canonical.split("\\s+");
        int runIndex = -1;
        for (int i = 1; i < parts.length; i++) {
            if (parts[i].equalsIgnoreCase("run")) {
                runIndex = i;
            }
        }

        if (runIndex < 0 || runIndex + 1 >= parts.length) return null;

        StringBuilder sb = new StringBuilder();
        for (int i = runIndex + 1; i < parts.length; i++) {
            if (i > runIndex + 1) sb.append(' ');
            sb.append(parts[i]);
        }
        return normFull(sb.toString());
    }

    private int longest(String raw,Set<String> ps){int b=-1; for(String p:ps)if(raw.startsWith(p)&&p.length()>b)b=p.length(); return b;}
    private Long parseDuration(String s){try{long n=Long.parseLong(s.substring(0,s.length()-1)); char c=s.charAt(s.length()-1); return switch(c){case 's'->n*1000L;case 'm'->n*60000L;case 'h'->n*3600000L;case 'd'->n*86400000L;default->null;};}catch(Exception e){return null;}}
    private String formatDuration(long ms){if(ms<0)return "0s"; long s=ms/1000,d=s/86400; s%=86400; long h=s/3600; s%=3600; long m=s/60; if(d>0)return d+"d "+h+"h"; if(h>0)return h+"h "+m+"m"; if(m>0)return m+"m"; return s+"s";}
    private List<String> filter(String in,List<String> vals){String l=in.toLowerCase(Locale.ROOT); return vals.stream().filter(v->v.toLowerCase(Locale.ROOT).startsWith(l)).sorted().collect(Collectors.toList());}
    private List<Player> resolvePlayers(String raw,CommandSender sender){List<Player> out=new ArrayList<>(); if(raw.startsWith("@")){try{for(Entity e:Bukkit.selectEntities(sender,raw))if(e instanceof Player p)out.add(p);}catch(Exception ex){sender.sendMessage("§cSélecteur invalide.");}} else {Player p=Bukkit.getPlayerExact(raw); if(p!=null)out.add(p); else sender.sendMessage("§cJoueur hors ligne/introuvable : "+raw);} return out;}
    private List<OfflinePlayer> resolveOffline(String raw,CommandSender sender){if(raw.startsWith("@"))return new ArrayList<>(resolvePlayers(raw,sender)); return List.of(Bukkit.getOfflinePlayer(raw));}
    private String name(OfflinePlayer p){return p.getName()==null?p.getUniqueId().toString():p.getName();}
    private List<String> getPlayersWithGrade(String g){List<String> r=new ArrayList<>(); for(Map.Entry<UUID,LinkedHashSet<String>> e:playerGrades.entrySet())if(e.getValue().contains(g))r.add(name(Bukkit.getOfflinePlayer(e.getKey()))); Collections.sort(r); return r;}

    private void ensureConfigDefaults(){ if(!getConfig().contains("presets"))getConfig().createSection("presets"); if(!getConfig().contains("temporaryGrades"))getConfig().createSection("temporaryGrades"); if(!getConfig().contains("playerGhosts"))getConfig().createSection("playerGhosts"); if(!getConfig().contains("adminGhosts"))getConfig().createSection("adminGhosts"); if(!getConfig().contains("sanctions"))getConfig().createSection("sanctions"); if(!getConfig().contains("commandBlockOwners"))getConfig().createSection("commandBlockOwners"); if(!getConfig().contains("settings.staffLogToFile"))getConfig().set("settings.staffLogToFile",true); if(!getConfig().contains("settings.staffLogToChat"))getConfig().set("settings.staffLogToChat",true); saveConfig();}
    private void loadData(){grades.clear();playerGrades.clear();temporaryGrades.clear();presets.clear();playerGhosts.clear();adminGhosts.clear();tempBans.clear();tempIpBans.clear();reloadConfig(); ConfigurationSection gs=getConfig().getConfigurationSection("grades"); if(gs!=null)for(String k:gs.getKeys(false)){String path="grades."+k+"."; Grade g=new Grade(normGrade(getConfig().getString(path+"name",k)),parseColor(getConfig().getString(path+"color","WHITE")),getConfig().getBoolean(path+"canGhost",false)); g.allowAll=getConfig().getBoolean(path+"allowAll",false); g.allowRead=getConfig().getBoolean(path+"allowRead",false); g.allowed.addAll(getConfig().getStringList(path+"allowed").stream().map(this::normRule).collect(Collectors.toSet())); g.denied.addAll(getConfig().getStringList(path+"denied").stream().map(this::normRule).collect(Collectors.toSet())); g.allowedExact.addAll(getConfig().getStringList(path+"allowedExact").stream().map(this::normRule).collect(Collectors.toSet())); g.deniedExact.addAll(getConfig().getStringList(path+"deniedExact").stream().map(this::normRule).collect(Collectors.toSet())); g.allowedPlugins.addAll(getConfig().getStringList(path+"allowedPlugins").stream().map(this::normGrade).collect(Collectors.toSet())); g.deniedPlugins.addAll(getConfig().getStringList(path+"deniedPlugins").stream().map(this::normGrade).collect(Collectors.toSet())); g.allowedDatapacks.addAll(getConfig().getStringList(path+"allowedDatapacks").stream().map(this::normGrade).collect(Collectors.toSet())); g.deniedDatapacks.addAll(getConfig().getStringList(path+"deniedDatapacks").stream().map(this::normGrade).collect(Collectors.toSet())); grades.put(k.toLowerCase(Locale.ROOT),g);} loadUuidSet("players",playerGrades); loadGhost("playerGhosts",playerGhosts); loadGhost("adminGhosts",adminGhosts); loadTempGrades(); loadPresets(); loadStringLong("sanctions.tempBans",tempBans); loadStringLong("sanctions.tempIpBans",tempIpBans); loadCommandBlockOwners();}
    private void loadUuidSet(String sec,Map<UUID,LinkedHashSet<String>> map){ConfigurationSection cs=getConfig().getConfigurationSection(sec); if(cs==null)return; for(String k:cs.getKeys(false))try{map.put(UUID.fromString(k),new LinkedHashSet<>(getConfig().getStringList(sec+"."+k).stream().map(this::normGrade).collect(Collectors.toList())));}catch(Exception ignored){}}
    private void loadGhost(String sec,Map<UUID,Set<String>> map){ConfigurationSection cs=getConfig().getConfigurationSection(sec); if(cs==null)return; for(String k:cs.getKeys(false))try{map.put(UUID.fromString(k),new HashSet<>(getConfig().getStringList(sec+"."+k).stream().map(this::normGrade).collect(Collectors.toSet())));}catch(Exception ignored){}}
    private void loadTempGrades(){ConfigurationSection cs=getConfig().getConfigurationSection("temporaryGrades"); if(cs==null)return; for(String u:cs.getKeys(false))try{UUID id=UUID.fromString(u); Map<String,Long> m=new HashMap<>(); ConfigurationSection inner=getConfig().getConfigurationSection("temporaryGrades."+u); if(inner!=null)for(String g:inner.getKeys(false))m.put(normGrade(g),inner.getLong(g)); temporaryGrades.put(id,m);}catch(Exception ignored){}}
    private void loadPresets(){ConfigurationSection cs=getConfig().getConfigurationSection("presets"); if(cs==null)return; for(String p:cs.getKeys(false)){Preset pr=new Preset(normGrade(p)); pr.rules.addAll(getConfig().getStringList("presets."+p+".rules")); presets.put(pr.name,pr);}}
    private void loadStringLong(String path,Map<String,Long> map){ConfigurationSection cs=getConfig().getConfigurationSection(path); if(cs==null)return; for(String k:cs.getKeys(false))map.put(k.toLowerCase(Locale.ROOT),cs.getLong(k));}
    private void loadCommandBlockOwners(){commandBlockOwners.clear(); ConfigurationSection cs=getConfig().getConfigurationSection("commandBlockOwners"); if(cs==null)return; for(String k:cs.getKeys(false))try{commandBlockOwners.put(k,UUID.fromString(getConfig().getString("commandBlockOwners."+k)));}catch(Exception ignored){}}
    private void saveData(){getConfig().set("grades",null);getConfig().set("players",null);getConfig().set("temporaryGrades",null);getConfig().set("presets",null);getConfig().set("playerGhosts",null);getConfig().set("adminGhosts",null); for(Map.Entry<String,Grade> e:grades.entrySet()){String p="grades."+e.getKey()+"."; Grade g=e.getValue(); getConfig().set(p+"name",g.name);getConfig().set(p+"color",g.color.name());getConfig().set(p+"canGhost",g.canGhost);getConfig().set(p+"allowAll",g.allowAll);getConfig().set(p+"allowRead",g.allowRead);getConfig().set(p+"allowed",new ArrayList<>(g.allowed));getConfig().set(p+"denied",new ArrayList<>(g.denied));getConfig().set(p+"allowedExact",new ArrayList<>(g.allowedExact));getConfig().set(p+"deniedExact",new ArrayList<>(g.deniedExact));getConfig().set(p+"allowedPlugins",new ArrayList<>(g.allowedPlugins));getConfig().set(p+"deniedPlugins",new ArrayList<>(g.deniedPlugins));getConfig().set(p+"allowedDatapacks",new ArrayList<>(g.allowedDatapacks));getConfig().set(p+"deniedDatapacks",new ArrayList<>(g.deniedDatapacks));} for(Map.Entry<UUID,LinkedHashSet<String>> e:playerGrades.entrySet())getConfig().set("players."+e.getKey(),new ArrayList<>(e.getValue())); for(Map.Entry<UUID,Map<String,Long>> e:temporaryGrades.entrySet())for(Map.Entry<String,Long> x:e.getValue().entrySet())getConfig().set("temporaryGrades."+e.getKey()+"."+x.getKey(),x.getValue()); for(Map.Entry<String,Preset> e:presets.entrySet())getConfig().set("presets."+e.getKey()+".rules",new ArrayList<>(e.getValue().rules)); for(Map.Entry<UUID,Set<String>> e:playerGhosts.entrySet())getConfig().set("playerGhosts."+e.getKey(),new ArrayList<>(e.getValue())); for(Map.Entry<UUID,Set<String>> e:adminGhosts.entrySet())getConfig().set("adminGhosts."+e.getKey(),new ArrayList<>(e.getValue())); getConfig().set("sanctions.tempBans",tempBans); getConfig().set("sanctions.tempIpBans",tempIpBans); getConfig().set("commandBlockOwners",null); for(Map.Entry<String,UUID> e:commandBlockOwners.entrySet())getConfig().set("commandBlockOwners."+e.getKey(),e.getValue().toString()); saveConfig();}

    private static class Grade{final String name; ChatColor color; boolean canGhost,allowAll=false,allowRead=false; Set<String> allowed=new HashSet<>(),denied=new HashSet<>(),allowedExact=new HashSet<>(),deniedExact=new HashSet<>(),allowedPlugins=new HashSet<>(),deniedPlugins=new HashSet<>(),allowedDatapacks=new HashSet<>(),deniedDatapacks=new HashSet<>(); Grade(String n,ChatColor c,boolean cg){name=n;color=c==null?ChatColor.WHITE:c;canGhost=cg;} Grade copy(String n){Grade g=new Grade(n,color,canGhost);g.allowAll=allowAll;g.allowRead=allowRead;g.allowed.addAll(allowed);g.denied.addAll(denied);g.allowedExact.addAll(allowedExact);g.deniedExact.addAll(deniedExact);g.allowedPlugins.addAll(allowedPlugins);g.deniedPlugins.addAll(deniedPlugins);g.allowedDatapacks.addAll(allowedDatapacks);g.deniedDatapacks.addAll(deniedDatapacks);return g;} String display(){return name.isEmpty()?name:Character.toUpperCase(name.charAt(0))+name.substring(1);} String colored(){return color+display()+ChatColor.RESET;}}
    private static class Preset{final String name; List<String> rules=new ArrayList<>(); Preset(String n){name=n;}}
    private static class AccessResult{final boolean hasAnyGrade,allowed;AccessResult(boolean h,boolean a){hasAnyGrade=h;allowed=a;}}
}
