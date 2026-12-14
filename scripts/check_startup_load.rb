# ruby scripts/check_startup_load.rb
# Exercise the MultiSaves title adapter without an Android device or game files.
require "tmpdir"

module Graphics
  def self.update; end
  def self.transition(_); end
  def self.freeze; end
end
module Input
  def self.trigger?(_) = false
end
module System
  def self.puts(*) = nil
end

load File.expand_path("../linux/pc_games/pokedaisy_companion.rb", __dir__)

module SaveData
  def self.each_slot(&block) = ["File A", "File B"].each(&block)
  def self.get_full_path(slot) = "#{slot}.rxdata"
  Player = Struct.new(:last_time_saved)
  def self.read_from_file(path)
    value = File.read(path)
    { value: value, player: Player.new({ "A" => Time.at(100), "B" => Time.at(10) }[value]) }
  end
  def self.valid?(data) = data[:value] != "bad"
end
class Scene_Map; end
class Scene_Intro
  def main = ($scene = :title)
end
class PokemonLoad_Scene
  def pbChoose(_commands, _index) = raise("manual menu was entered")
end
class PokemonLoadScreen
  def initialize(scene) = (@scene = scene)
  def load_save_file(_path) = raise("Continue must use the exact slot's validated data")
  def pbStartLoadScreen
    data = load_save_file(SaveData.get_full_path(@selected_file))
    raise "Continue was not selected" unless @scene.pbChoose([@selected_file], 0) == 0
    $loaded = data[:value]
    $scene = Scene_Map.new
  end
end

def start(wanted)
  PokeDaisyCompanion.startup_load = wanted
  PokeDaisyCompanion.hook_startup_load
  Scene_Intro.new.main
end

Dir.mktmpdir do |dir|
  Dir.chdir(dir) do
    start(true)
    raise "no save must show the title" unless $scene == :title
    File.write("File A.rxdata", "A")
    File.write("File B.rxdata", "B")
    File.write("Backup000.rxdata", "not a slot")
    # A backup written without preserving mtimes can reverse the order on disk.
    File.utime(10, 10, "File A.rxdata")
    File.utime(100, 100, "File B.rxdata")
    start(true)
    raise "PLAY must load the newest slot" unless $scene.is_a?(Scene_Map) && $loaded == "A"
    start("File B.rxdata")
    raise "SAVES must load the chosen slot" unless $scene.is_a?(Scene_Map) && $loaded == "B"
    Scene_Intro.new.main
    raise "the launch choice must be one-shot" unless $scene == :title
    File.write("File B.rxdata", "bad")
    start("File B.rxdata")
    raise "invalid slot must show the title" unless $scene == :title
    start("File Z.rxdata")
    raise "missing slot must show the title, not a different slot" unless $scene == :title
  end
end
puts "PASS: newest, exact slot, one-shot, empty, missing and invalid"
