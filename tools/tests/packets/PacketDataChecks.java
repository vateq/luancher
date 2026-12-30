package dev.luancher.mod;

import com.mojang.brigadier.arguments.*;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import io.netty.buffer.Unpooled;
import net.minecraft.commands.arguments.*;
import net.minecraft.core.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.syncher.SynchedEntityData.DataValue;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.npc.villager.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.item.crafting.display.*;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import party.iroiro.luajava.lua51.Lua51;

import static dev.luancher.mod.PacketChecks.check;
import static net.minecraft.network.syncher.EntityDataSerializers.*;

/** Exercise the packet returned by Lua Modify through the corresponding vanilla wire codec. */
final class PacketDataChecks {
    private static <T extends Packet<?>> T edit(Lua51 lua, T before, StreamCodec<? super RegistryFriendlyByteBuf, T> codec,
                                               String body) throws Exception {
        lua.push(PacketSpy.keep(before, false, PacketChecks.owner, 0, 0));
        lua.setGlobal("dataId");
        lua.run("local p=ps.GetInfo(dataId); " + body + "\n changedId = copy.Id");
        lua.getGlobal("changedId");
        long id = (long) lua.toNumber(-1);
        lua.pop(1);
        var find = PacketSpy.class.getDeclaredMethod("find", long.class);
        find.setAccessible(true);
        var entry = find.invoke(null, id);
        var packet = entry.getClass().getDeclaredMethod("packet");
        packet.setAccessible(true);
        @SuppressWarnings("unchecked") T changed = (T) packet.invoke(entry);
        check(changed != before && changed.getClass() == before.getClass(), "expected a copy");
        var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
        try {
            codec.encode(buf, changed);
            var decoded = codec.decode(buf);
            check(!buf.isReadable(), "trailing bytes in " + before.type());
            return decoded;
        } finally {
            buf.release();
            lua.run("ps.ClearCapture(); assert(not ps.IsKept(dataId) and not ps.IsKept(changedId))");
        }
    }

    private static void metadata(Lua51 lua) throws Exception {
        var villager = new VillagerData(BuiltInRegistries.VILLAGER_TYPE.getOrThrow(VillagerType.PLAINS),
            BuiltInRegistries.VILLAGER_PROFESSION.getOrThrow(VillagerProfession.NONE), 1);
        // A built-in registry exercises the same holder path without importing a server's variants.
        var serializer = net.minecraft.network.syncher.EntityDataSerializer.forValueType(
            net.minecraft.network.codec.ByteBufCodecs.holderRegistry(net.minecraft.core.registries.Registries.VILLAGER_TYPE));
        var original = new ClientboundSetEntityDataPacket(7, List.of(new DataValue<>(0, serializer, villager.type())));
        var variant = (ClientboundSetEntityDataPacket) PacketSpy.rebuildJson(original,
            "{\"packedItems\":{\"Patch\":[{\"id\":0,\"value\":\"desert\"}]}}");
        check(variant.packedItems().getFirst().value().equals(BuiltInRegistries.VILLAGER_TYPE.getOrThrow(VillagerType.DESERT)),
            "registry holder changed");
        var packet = new ClientboundSetEntityDataPacket(7, List.of(
            new DataValue<>(1, OPTIONAL_COMPONENT, Optional.empty()),
            new DataValue<>(2, OPTIONAL_BLOCK_POS, Optional.empty()),
            new DataValue<>(3, OPTIONAL_GLOBAL_POS, Optional.empty()),
            new DataValue<>(4, OPTIONAL_BLOCK_STATE, Optional.empty()),
            new DataValue<>(5, OPTIONAL_LIVING_ENTITY_REFERENCE, Optional.empty()),
            new DataValue<>(6, ITEM_STACK, ItemStack.EMPTY),
            new DataValue<>(7, ROTATIONS, new Rotations(0,0,0)),
            new DataValue<>(8, PARTICLE, ParticleTypes.FLAME),
            new DataValue<>(9, PARTICLES, List.of()),
            new DataValue<>(10, VILLAGER_DATA, villager),
            new DataValue<>(11, RESOLVABLE_PROFILE, ResolvableProfile.createUnresolved("Demo")),
            new DataValue<>(12, BLOCK_STATE, net.minecraft.world.level.block.Blocks.STONE.defaultBlockState())));
        var result = edit(lua, packet, ClientboundSetEntityDataPacket.STREAM_CODEC, """
            local function get(n, source) return ps.GetField(source or p, "packedItems."..n..".value", true) end
            local function change(n,v) return ps.Modify(p,{packedItems={Patch={{id=n,value=v}}}}) end
            local pos = {X=5,Y=64,Z=7}
            local uuid = "00000000-0000-0000-0000-000000000001"
            local copy = ps.Modify(p,{packedItems={Patch={
              {id=1,value="Test"}, {id=2,value=pos},
              {id=3,value={dimension="minecraft:dimension|minecraft:overworld",pos=pos}},
              {id=4,value="oak_log[axis=z]"}, {id=5,value=uuid},
              {id=6,value={Id="stone",Count=2}}, {id=7,value={X=1,Y=2,Z=3}},
              {id=8,value={Json='{"type":"minecraft:smoke"}'}}, {id=9,value={get(8)}},
              {id=10,value=get(10)}, {id=11,value=get(11)}, {id=12,value="dirt"}
            }}})
            assert(get(1,copy)=="Test" and get(2,copy).X==5 and get(3,copy).pos.Y==64)
            assert(get(4,copy)=="minecraft:oak_log[axis=z]" and get(5,copy)==uuid)
            assert(get(8,copy).Json:find("smoke") and get(9,copy)[1].Json:find("flame"))
            for id=1,5 do
                local clear=ps.Modify(copy,{packedItems={Patch={{id=id,value={Present=false}}}}})
                assert(get(id,clear).Present==false and get(id).Present==false)
                assert(not pcall(change,id,{Present=false,extra=true}))
            end
            assert(not pcall(change,3,{dimension="minecraft:item|minecraft:apple",pos=pos}))
            assert(not pcall(change,4,"air") and not pcall(change,4,"stone trailing"))
            assert(not pcall(change,5,"bad") and not pcall(change,6,"unknown_item"))
            assert(not pcall(change,7,{X=1}) and not pcall(change,9,{{Json="{}"}}))
            assert(not pcall(change,12,"oak_log[axis=no]"))
            """);
        var data = result.packedItems();
        check(data.size() == 12 && data.get(1).value().equals(Optional.of(new BlockPos(5,64,7))), "optional position");
        check(data.get(5).value() instanceof ItemStack stack && stack.is(Items.STONE) && stack.getCount() == 2, "stack");
        check(data.get(6).value().equals(new Rotations(1,2,3)) && data.get(7).value() == ParticleTypes.SMOKE, "rotation and particle");
        check(data.get(9).value().equals(villager) && data.get(10).value() instanceof ResolvableProfile, "villager and profile");
        for (int i=0; i<data.size(); i++)
            check(data.get(i).id() == i+1 && data.get(i).serializer() == packet.packedItems().get(i).serializer(), "serializer order");
    }

    private static void recipes(Lua51 lua) throws Exception {
        var empty = SlotDisplay.Empty.INSTANCE;
        var display = new ShapelessCraftingRecipeDisplay(List.of(empty), empty, empty);
        var contents = new RecipeDisplayEntry(new RecipeDisplayId(4), display, OptionalInt.empty(),
            RecipeBookCategories.CRAFTING_MISC, Optional.of(List.of(Ingredient.of(Items.STONE))));
        var packet = new ClientboundRecipeBookAddPacket(List.of(new ClientboundRecipeBookAddPacket.Entry(contents, (byte) 1)), true);
        var result = edit(lua, packet, ClientboundRecipeBookAddPacket.STREAM_CODEC, """
            local fields=ps.ExportFields(p)
            local data=fields.entries[1].contents
            assert(data.craftingRequirements[1].Json:find("stone"))
            data.craftingRequirements={{Json='"minecraft:dirt"'}}
            local copy=ps.Modify(p,fields)
            local field="entries.1.contents.craftingRequirements.1"
            assert(ps.GetField(copy,field,true).Json:find("dirt") and ps.GetField(p,field,true).Json:find("stone"))
            local made=ps.Create(p.Class,ps.ExportFields(copy),p.Direction)
            assert(ps.GetField(made,field,true).Json:find("dirt"))
            assert(ps.ToCode(copy):find("minecraft:dirt"))
            data.category="unknown_category"
            assert(not pcall(ps.Modify,p,{entries={{contents=data}}}))
            """);
        var changed = result.entries().getFirst().contents();
        check(changed.craftingRequirements().orElseThrow().getFirst().test(new ItemStack(Items.DIRT))
            && changed.category() == contents.category() && changed.display().equals(display), "recipe contents");
    }

    private static void commands(Lua51 lua) throws Exception {
        var root = new RootCommandNode<Object>();
        var args = List.of(IntegerArgumentType.integer(0, 20), LongArgumentType.longArg(0,20),
            DoubleArgumentType.doubleArg(0,20), FloatArgumentType.floatArg(0,20));
        for (int i=0; i<args.size(); i++) root.addChild(RequiredArgumentBuilder.argument("arg"+i,args.get(i)).build());
        root.addChild(RequiredArgumentBuilder.argument("word", StringArgumentType.word()).build());
        root.addChild(RequiredArgumentBuilder.argument("target", net.minecraft.commands.arguments.EntityArgument.entities()).build());
        root.addChild(RequiredArgumentBuilder.argument("ticks", TimeArgument.time()).build());
        root.addChild(RequiredArgumentBuilder.argument("score", ScoreHolderArgument.scoreHolder()).build());
        var context = net.minecraft.commands.CommandBuildContext.simple(
            RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY), net.minecraft.world.flag.FeatureFlags.DEFAULT_FLAGS);
        var resources = List.of(ResourceArgument.resource(context, Registries.ITEM), ResourceKeyArgument.key(Registries.ITEM),
            ResourceSelectorArgument.resourceSelector(context, Registries.ITEM),
            ResourceOrTagArgument.resourceOrTag(context, Registries.ITEM), ResourceOrTagKeyArgument.resourceOrTagKey(Registries.ITEM));
        for (int i=0; i<resources.size(); i++) root.addChild(RequiredArgumentBuilder.argument("registry"+i,resources.get(i)).build());
        var packet = new ClientboundCommandsPacket(root, new ClientboundCommandsPacket.NodeInspector<>() {
            public Identifier suggestionId(ArgumentCommandNode<Object,?> n) { return null; }
            public boolean isExecutable(CommandNode<Object> n) { return false; }
            public boolean isRestricted(CommandNode<Object> n) { return false; }
        });
        var result = edit(lua, packet, ClientboundCommandsPacket.STREAM_CODEC, """
            local _, count = ps.GetField(p, "entries", {Count=0})
            assert(count==14)
            local entries={}
            for i=1,count do entries[i]={} end
            local function path(i) return "entries."..i..".stub.argumentType" end
            for i=2,5 do
                assert(ps.GetField(p,path(i)..".max")==20)
                entries[i]={stub={argumentType={min=i}}}
            end
            entries[6]={stub={argumentType={type="GREEDY_PHRASE"}}}
            entries[7]={stub={argumentType={playersOnly=true}}}
            entries[8]={stub={argumentType={min=12}}}
            entries[9]={stub={argumentType={multiple=true}}}
            for i=10,14 do entries[i]={stub={argumentType={registryKey="block"}}} end
            local copy=ps.Modify(p,{entries=entries})
            entries[10].stub.argumentType.registryKey="missing_registry"
            assert(not pcall(ps.Modify,p,{entries=entries}))
            entries[10].stub.argumentType.registryKey="block"
            for i=2,5 do
                assert(ps.GetField(copy,path(i)..".min")==i and ps.GetField(p,path(i)..".min")==0)
                entries[i].stub.argumentType.min=21
                assert(not pcall(ps.Modify,p,{entries=entries}))
                entries[i].stub.argumentType.min=i
            end
            """);
        lua.push(PacketSpy.keep(result, false, PacketChecks.owner, 0, 0));
        lua.setGlobal("decoded");
        lua.run("for i=2,5 do assert(ps.GetField(decoded,'entries.'..i..'.stub.argumentType.min')==i) end");
        lua.run("assert(ps.GetField(decoded,'entries.6.stub.argumentType.type')=='GREEDY_PHRASE')");
        lua.run("""
            local function param(i,key) return ps.GetField(decoded,"entries."..i..".stub.argumentType."..key) end
            assert(param(7,"playersOnly") and param(8,"min")==12 and param(9,"multiple"))
            for i=10,14 do assert(param(i,"registryKey")=="minecraft:block") end
            ps.ClearCapture()
            """);
    }

    static void run(Lua51 lua) throws Exception {
        // The two fixture items have no component patches. Avoid loading data packs or a level.
        for (var item : List.of(Items.STONE, Items.DIRT)) {
            var holder = item.builtInRegistryHolder();
            if (!holder.areComponentsBound()) holder.bindComponents(net.minecraft.core.component.DataComponentMap.EMPTY);
        }
        metadata(lua);
        recipes(lua);
        commands(lua);
        System.out.println("PASS metadata, recipe book and command argument codec round trips");
    }
}
