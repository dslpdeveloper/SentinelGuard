redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', ARGV[5])
redis.call('ZADD', KEYS[1], 'NX', ARGV[2], ARGV[1])
redis.call('PEXPIRE', KEYS[1], ARGV[6])

return {
    redis.call('ZCOUNT', KEYS[1], '(' .. ARGV[3], '+inf'),
    redis.call('ZCOUNT', KEYS[1], '(' .. ARGV[4], '+inf'),
    redis.call('ZCARD', KEYS[1])
}