# ruby scripts/check_fusion_offline_sprites.rb linux/pc_games/pokedaisy_companion.rb
# The WASI preload leaves local Infinite Fusion sprites usable without running the updater.
module Graphics
  def self.update(*) = nil
end

module Input
  def self.trigger?(*) = false
end

module Susanoo
  def self.guest? = @guest
  def self.enter_guest = (@guest = true)
end

class PIFSpriteExtracter
  def download_new_spritesheet(_sprite)
    raise Errno::EROFS, 'rate-limit log in the game directory'
  end

  def load_sprite(sprite)
    download_new_spritesheet(sprite)
    :local_sheet
  rescue Errno::EROFS
    :missing_sprite
  end
end

def check_for_spritepack_update = :prompt

def checkEnableSpritesDownload = :prompt

load ARGV.fetch(0)
loader = PIFSpriteExtracter.new
PokeDaisyCompanion.hook_fusion_offline_sprites
raise 'native updater was changed' unless loader.load_sprite(:base) == :missing_sprite
raise 'native prompt was changed' unless check_for_spritepack_update == :prompt
raise 'native enable-download prompt was changed' unless checkEnableSpritesDownload == :prompt

Susanoo.enter_guest
2.times { PokeDaisyCompanion.hook_fusion_offline_sprites }
raise 'local sprite was not loaded' unless loader.load_sprite(:base) == :local_sheet
raise 'offline spritepack prompt was attempted' unless check_for_spritepack_update.nil?
raise 'offline enable-download prompt was attempted' unless checkEnableSpritesDownload.nil?
raise 'sprite cache was not initialized' unless $updated_spritesheets == []
raise 'top-level method visibility changed' unless Object.private_method_defined?(:check_for_spritepack_update)
puts 'ok: WASI disables only the sprite updater and keeps local loading'
