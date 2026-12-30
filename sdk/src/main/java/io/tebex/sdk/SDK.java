package io.tebex.sdk;

import com.google.gson.*;
import io.tebex.sdk.exception.ServerNotFoundException;
import io.tebex.sdk.exception.ServerNotSetupException;
import io.tebex.sdk.obj.Package;
import io.tebex.sdk.obj.*;
import io.tebex.sdk.platform.BasePluginPlatform;
import io.tebex.sdk.request.TebexRequest;
import io.tebex.sdk.request.builder.CreateCouponRequest;
import io.tebex.sdk.request.interceptor.LoggingInterceptor;
import io.tebex.sdk.request.response.DuePlayersResponse;
import io.tebex.sdk.request.response.OfflineCommandsResponse;
import io.tebex.sdk.request.response.PaginatedResponse;
import io.tebex.sdk.request.response.ServerInformation;
import io.tebex.sdk.triage.PluginEvent;
import io.tebex.sdk.util.Pagination;
import lombok.Getter;
import lombok.Setter;
import okhttp3.OkHttpClient;
import okhttp3.ResponseBody;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * The main SDK class for interacting with the Tebex API.
 */
public class SDK {
    private final AtomicBoolean sendingPluginEvents = new AtomicBoolean(false);
    /** The platform the SDK is executing on */
    private BasePluginPlatform platform;

    @Setter @Getter
    private String secretKey;

    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .setDateFormat("yyyy-MM-dd HH:mm:ss")
            .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
            .create();
    private final OkHttpClient HTTP_CLIENT = new OkHttpClient().newBuilder().retryOnConnectionFailure(true)
            .addInterceptor(new LoggingInterceptor())
            .addNetworkInterceptor(chain -> {
                return chain.proceed(chain.request().newBuilder().header("User-Agent", "Minecraft-" + platform.getType().name() + "-" + platform.getTelemetry().getServerVersion() + "/Tebex-" + platform.getPluginVersion()).build());
            })
            .build();

    /**
     * Constructs a new SDK instance with the specified platform and secret key.
     *
     * @param platform  The platform on which the SDK is running.
     * @param secretKey The secret key for authentication.
     */
    public SDK(BasePluginPlatform platform, String secretKey) {
        this.platform = platform;
        this.secretKey = secretKey;
    }

    public void shutdown() {
        HTTP_CLIENT.connectionPool().evictAll();
        HTTP_CLIENT.dispatcher().executorService().shutdownNow();
        TebexRequest.shutdownNow();
    }

    public boolean isSetup() {
        synchronized(this) {
            return secretKey == null || secretKey.trim().isEmpty();
        }
    }

    /**
     * Retrieves information about the server.
     *
     * @return A CompletableFuture that contains the ServerInformation object.
     */
    public CompletableFuture<ServerInformation> getServerInformation() {
        return request("/information").withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404 || response.code() == 403) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            try {
                JsonObject jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);
                JsonObject account = jsonObject.getAsJsonObject("account");
                JsonObject server = jsonObject.getAsJsonObject("server");
                JsonObject currency = account.getAsJsonObject("currency");

                return new ServerInformation(
                        new ServerInformation.Store(
                                account.get("id").getAsInt(),
                                account.get("domain").getAsString(),
                                account.get("name").getAsString(),
                                new ServerInformation.Store.Currency(currency.get("iso_4217").getAsString(), currency.get("symbol").getAsString()),
                                account.get("online_mode").getAsBoolean(),
                                account.get("game_type").getAsString(), account.get("log_events").getAsBoolean()
                        ),
                        new ServerInformation.Server(server.get("id").getAsInt(), server.get("name").getAsString())
                );
            } catch (IOException e) {
                platform.error("Unexpected response when getting store information: " + e.getMessage(), e);
                throw new CompletionException(new IOException("Unexpected response when getting store information. " + e.getMessage()));
            }
        });
    }

    /**
     * Get the players who have commands due to be executed when they next login.
     *
     * @return A CompletableFuture that contains the DuePlayersResponse object.
     */
    public CompletableFuture<DuePlayersResponse> getDuePlayers() {
        if (!platform.isSetup()) {
            CompletableFuture<DuePlayersResponse> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        return request("/queue").withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            try {
                JsonObject jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);
                JsonObject meta = jsonObject.get("meta").getAsJsonObject();
                JsonArray server = jsonObject.get("players").getAsJsonArray();

                List<QueuedPlayer> players = new ArrayList<>();
                for(JsonElement element : server) {
                    JsonObject asJsonObject = element.getAsJsonObject();
                    players.add(QueuedPlayer.fromJson(asJsonObject));
                }

                return new DuePlayersResponse(meta.get("execute_offline").getAsBoolean(), meta.get("next_check").getAsInt(), meta.get("more").getAsBoolean(), players);
            } catch (IOException e) {
                platform.error("Unexpected response when getting due players: " + e.getMessage(), e);
                throw new CompletionException(new IOException("Unexpected response when getting due players. " + e.getMessage()));
            }
        });
    }

    /**
     * Get the offline commands that are due to be executed.
     *
     * @return A CompletableFuture that contains the OfflineCommandsResponse object.
     */
    public CompletableFuture<OfflineCommandsResponse> getOfflineCommands() {
        if (!platform.isSetup()) {
            CompletableFuture<OfflineCommandsResponse> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        return request("/queue/offline-commands").withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            try {
                JsonObject jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);
                JsonObject meta = jsonObject.get("meta").getAsJsonObject();
                JsonArray commands = jsonObject.get("commands").getAsJsonArray();

                List<QueuedCommand> offlineCommands = new ArrayList<>();
                for(JsonElement element : commands) {
                    JsonObject commandJson = element.getAsJsonObject();
                    JsonObject conditions = commandJson.get("conditions").getAsJsonObject();

                    QueuedPlayer queuedPlayer = QueuedPlayer.fromJson(commandJson.get("player").getAsJsonObject());
                    int packageId = commandJson.get("package").isJsonNull() ? 0 : commandJson.get("package").getAsInt();
                    int paymentId = commandJson.get("payment").isJsonNull() ? 0 : commandJson.get("payment").getAsInt();

                    offlineCommands.add(new QueuedCommand(
                            commandJson.get("id").getAsInt(),
                            platform.getPlaceholderManager().handlePlaceholders(queuedPlayer, commandJson.get("command").getAsString()),
                            paymentId,
                            packageId,
                            conditions.has("delay") ? conditions.get("delay").getAsInt() : 0,
                            conditions.has("slots") ? conditions.get("slots").getAsInt() : 0,
                            queuedPlayer, false
                    ));
                }

                return new OfflineCommandsResponse(meta.get("limited").getAsBoolean(), offlineCommands);
            } catch (IOException e) {
                platform.error("Unexpected response when getting offline commands: " + e.getMessage(), e);
                throw new CompletionException(new IOException("Unexpected response when getting offfline commands. " + e.getMessage()));
            }
        });
    }

    /**
     * Get the online commands that are due to be executed for a particular player.
     *
     * @param player The player for whom to retrieve commands.
     * @return A CompletableFuture that contains a list of QueuedCommand objects.
     */
    public CompletableFuture<List<QueuedCommand>> getOnlineCommands(QueuedPlayer player) {
        if (!platform.isSetup()) {
            CompletableFuture<List<QueuedCommand>> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        return request("/queue/online-commands/" + player.getId()).withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            try {
                JsonObject jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);
                JsonArray commands = jsonObject.getAsJsonArray("commands");

                List<QueuedCommand> queuedCommands = new ArrayList<>();
                for(JsonElement element : commands) {
                    JsonObject commandJson = element.getAsJsonObject();
                    JsonObject conditions = commandJson.getAsJsonObject("conditions");

                    int packageId = commandJson.get("package").isJsonNull() ? 0 : commandJson.get("package").getAsInt();
                    int paymentId = commandJson.get("payment").isJsonNull() ? 0 : commandJson.get("payment").getAsInt();

                    queuedCommands.add(new QueuedCommand(
                            commandJson.get("id").getAsInt(),
                            commandJson.get("command").getAsString(),
                            paymentId,
                            packageId,
                            conditions.has("delay") ? conditions.get("delay").getAsInt() : 0,
                            conditions.has("slots") ? conditions.get("slots").getAsInt() : 0,
                            player, true
                    ));
                }

                return queuedCommands;
            } catch (IOException e) {
                platform.error("Unexpected response when getting online commands for player: " + e.getMessage(), e);
                throw new CompletionException(new IOException("Unexpected response when getting online commands for player  " + player.getName() + ". " + e.getMessage()));
            }
        });
    }

    /**
     * Delete one or more commands which have been executed on the game server.
     *
     * @param ids The IDs of the commands to delete.
     * @return A CompletableFuture that returns true if the commands were deleted successfully.
     */
    public CompletableFuture<Boolean> deleteCommands(List<Integer> ids) {
        if (!platform.isSetup()) {
            CompletableFuture<Boolean> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        JsonArray idArray = new JsonArray();
        ids.forEach(idArray::add);

        JsonObject body = new JsonObject();
        body.add("ids", idArray);

        return request("/queue").withBody(GSON.toJson(body), "DELETE").withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 204) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            return true;
        });
    }

    /**
     * Get all community goals.
     *
     * @return A CompletableFuture that returns a list of CommunityGoal objects.
     */
    public CompletableFuture<List<CommunityGoal>> getCommunityGoals() {
        if (!platform.isSetup()) {
            CompletableFuture<List<CommunityGoal>> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        return request("/community_goals").withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            try {
                JsonArray jsonObject = GSON.fromJson(response.body().string(), JsonArray.class);
                return jsonObject.asList().stream().map(item -> CommunityGoal.fromJsonObject(item.getAsJsonObject())).collect(Collectors.toList());
            } catch (IOException e) {
                platform.error("Unexpected response when getting store community goals: " + e.getMessage(), e);
                throw new CompletionException(new IOException("Unexpected response when getting store community goals. " + e.getMessage()));
            }
        });
    }

    /**
     * Get a specific community goal.
     *
     * @param communityGoalId The ID of the community goal to retrieve.
     * @return A CompletableFuture that contains the CommunityGoal object.
     */
    public CompletableFuture<CommunityGoal> getCommunityGoal(int communityGoalId) {
        if (!platform.isSetup()) {
            CompletableFuture<CommunityGoal> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        return request("/community_goals/" + communityGoalId).withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            try {
                JsonObject jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);
                return CommunityGoal.fromJsonObject(jsonObject);
            } catch (IOException e) {
                platform.error("Unexpected response when getting store community goal " + communityGoalId, e);
                throw new CompletionException(new IOException("Unexpected response when getting store community goal " + communityGoalId + ". " + e.getMessage()));
            }
        });
    }

    /**
     * Create a checkout URL for a package.
     *
     * @param packageId The ID of the package for which to create a checkout URL.
     * @param username  The username of the user who will be checking out.
     * @return A CompletableFuture that contains the CheckoutUrl object.
     */
    public CompletableFuture<CheckoutUrl> createCheckoutUrl(int packageId, String username) {
        if (!platform.isSetup()) {
            CompletableFuture<CheckoutUrl> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("package_id", packageId);
        payload.addProperty("username", username);

        return request("/checkout").withBody(GSON.toJson(payload)).withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if (response.code() == 400) {
                JsonObject jsonObject = null;
                try {
                    jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);
                } catch (IOException e) {
                    throw new CompletionException(new IOException("Unable to parse error response: " + e.getMessage()));
                }
                if (jsonObject.has("error_message")) {
                    throw new CompletionException(new IOException(jsonObject.get("error_message").getAsString()));
                } else {
                    throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
                }
            } else if(response.code() != 201) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            try {
                return GSON.fromJson(response.body().string(), CheckoutUrl.class);
            } catch (IOException e) {
                platform.error("Unexpected response when creating checkout url for package " + packageId + " and player " + username, e);
                throw new CompletionException(new IOException("Unexpected response when creating checkout url for package " + packageId + ". " + e.getMessage()));
            }
        });
    }

    /**
     * Get all coupons.
     *
     * @return A CompletableFuture that returns a PaginatedResponse of Coupon objects.
     */
    public CompletableFuture<PaginatedResponse<Coupon>> getCoupons() {
        if (!platform.isSetup()) {
            CompletableFuture<PaginatedResponse<Coupon>> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        return request("/coupons").withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            try {
                JsonObject jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);

                return new PaginatedResponse<>(
                        Pagination.fromJsonObject(jsonObject.getAsJsonObject("pagination")),
                        jsonObject.getAsJsonArray("data").asList().stream().map(item -> Coupon.fromJsonObject(item.getAsJsonObject())).collect(Collectors.toList())
                );
            } catch (IOException e) {
                platform.error("Unexpected response when getting store coupons: " + e.getMessage(), e);
                throw new CompletionException(new IOException("Unexpected response when getting store coupons. " + e.getMessage()));
            }
        });
    }

    /**
     * Get a specific coupon.
     *
     * @param id The ID of the coupon to retrieve.
     * @return A CompletableFuture that contains the Coupon object.
     */
    public CompletableFuture<Coupon> getCoupon(int id) {
        if (!platform.isSetup()) {
            CompletableFuture<Coupon> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        return request("/coupons/" + id).withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            try {
                JsonObject jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);
                return Coupon.fromJsonObject(jsonObject.get("data").getAsJsonObject());
            } catch (IOException e) {
                platform.error("Unexpected response when getting store coupon " + id + ": " + e.getMessage(), e);
                throw new CompletionException(new IOException("Unexpected response when getting store coupon " + id + ". " + e.getMessage()));
            }
        });
    }

    /**
     * Create a coupon.
     *
     * @return A CompletableFuture that contains the new Coupon object.
     */
    public CompletableFuture<Coupon> createCoupon(CreateCouponRequest createCouponRequest) {
        if (!platform.isSetup()) {
            CompletableFuture<Coupon> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("code", createCouponRequest.getCode());
        payload.addProperty("effective_on", createCouponRequest.getEffectiveOn().name().toLowerCase());

        JsonArray idArray = new JsonArray();
        createCouponRequest.getEffectiveIds().forEach(idArray::add);

        if(createCouponRequest.getEffectiveOn() == CreateCouponRequest.EffectiveOn.PACKAGE) {
            payload.add("packages", idArray);
        } else if(createCouponRequest.getEffectiveOn() == CreateCouponRequest.EffectiveOn.CATEGORY) {
            payload.add("categories", idArray);
        }

        payload.addProperty("discount_type", createCouponRequest.getDiscountType().name().toLowerCase());

        payload.addProperty("discount_percentage", createCouponRequest.getDiscountValue());
        payload.addProperty("discount_amount", createCouponRequest.getDiscountValue());

        payload.addProperty("redeem_unlimited", createCouponRequest.isRedeemUnlimited());
        payload.addProperty("expire_never", ! createCouponRequest.isCanExpire());

        if(! createCouponRequest.isRedeemUnlimited()) {
            payload.addProperty("expire_limit", createCouponRequest.getExpiryLimit());
        }

        if(createCouponRequest.isCanExpire()) {
            if(createCouponRequest.getExpiryDate() == null) {
                throw new RuntimeException("Coupon has expiry set to true, but no expiry date exists");
            }
            payload.addProperty("expire_date", createCouponRequest.getExpiryDate().toString());
        }

        payload.addProperty("start_date", createCouponRequest.getStartDate().toString());
        payload.addProperty("basket_type", createCouponRequest.getBasketType().name().toLowerCase());
        payload.addProperty("minimum", createCouponRequest.getMinimum());
        payload.addProperty("discount_application_method", createCouponRequest.getDiscountMethod().getValue());
        payload.addProperty("username", createCouponRequest.getUsername());
        payload.addProperty("note", createCouponRequest.getNote());

        return request("/coupons").withBody(GSON.toJson(payload)).withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                try {
                    JsonObject jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);
                    if(jsonObject.has("error_message")) {
                        throw new CompletionException(new IOException(jsonObject.get("error_message").getAsString()));
                    }

                    throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }

            try {
                JsonObject jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);
                return Coupon.fromJsonObject(jsonObject.getAsJsonObject("data"));
            } catch (IOException e) {
                platform.error("Unexpected response when getting store coupons: " + e.getMessage(), e);
                throw new CompletionException(new IOException("Unexpected response when getting store coupons. " + e.getMessage()));
            }
        });
    }

    /**
     * Get the store listing.
     *
     * @return A CompletableFuture that contains a List of Category objects.
     */
    public CompletableFuture<List<Category>> getListing() {
        if (!platform.isSetup()) {
            CompletableFuture<List<Category>> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        return request("/listing").withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                try {
                    JsonObject jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);
                    if(jsonObject.has("error_message")) {
                        throw new CompletionException(new IOException(jsonObject.get("error_message").getAsString()));
                    }

                    throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
            }

            try {
                JsonObject jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);

                return jsonObject.getAsJsonArray("categories")
                        .asList()
                        .stream()
                        .map(category -> Category.fromJsonObject(category.getAsJsonObject()))
                        .collect(Collectors.toList());
            } catch (IOException e) {
                platform.error("Unexpected response when getting store listings: " + e.getMessage(), e);
                throw new CompletionException(new IOException("Unexpected response when getting listings"));
            }
        });
    }

    /**
     * Delete a coupon.
     *
     * @param id The ID of the coupon to delete.
     * @return A CompletableFuture that returns true if the coupon was deleted successfully.
     */
    public CompletableFuture<Boolean> deleteCoupon(int id) {
        if (!platform.isSetup()) {
            CompletableFuture<Boolean> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        return request("/coupons/" + id).delete().withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 204) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            return true;
        });
    }

    public CompletableFuture<Boolean> sendJoinEvents(List<ServerEvent> events) {
        if (!platform.isSetup()) {
            CompletableFuture<Boolean> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        return _batchServerEvents(events, 0, 100);
    }

    private CompletableFuture<Boolean> _batchServerEvents(List<ServerEvent> events, int offset, int batchSize) {
        List<ServerEvent> batch = events.subList(offset, Math.min(offset + batchSize, events.size()));

        return request("/events")
                .withBody(GSON.toJson(batch))
                .withSecretKey(secretKey)
                .sendAsync()
                .thenCompose(response -> {
                    if (response.code() == 404) {
                        throw new CompletionException(new ServerNotFoundException());
                    } else if (response.code() == 413) {  // "Request Entity Too Large"
                        int newBatchSize = batchSize / 2;
                        if (newBatchSize < 1) {
                            this.platform.error("Server events batch size is too small", new IOException("Batch size too small"));
                            return CompletableFuture.completedFuture(false);
                        }
                        return _batchServerEvents(events, offset, newBatchSize); // Retry with smaller batch size
                    } else if (response.code() != 204) {
                        this.platform.error("Unexpected status code when sending server events", new IOException("Unexpected status code (" + response.code() + ")"));
                        return CompletableFuture.completedFuture(false);
                    }

                    // If we have more events available, send the next batch
                    if (offset + batchSize < events.size()) {
                        return _batchServerEvents(events, offset + batchSize, batchSize);
                    } else { // No more events, all batches sent
                        return CompletableFuture.completedFuture(true);
                    }
                });
    }

    /**
     * Get a specific package.
     *
     * @param id The ID of the package to retrieve.
     * @return A CompletableFuture that contains the Package object.
     */
    public CompletableFuture<Package> getPackage(int id) {
        if (!platform.isSetup()) {
            CompletableFuture<Package> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        return request("/package/" + id).withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            try {
                return Package.fromJsonObject(GSON.fromJson(response.body().string(), JsonObject.class));
            } catch (IOException e) {
                throw new CompletionException(new IOException("Unexpected response, unable to parse package info: " + e.getMessage()));
            }
        });
    }

    /**
     * Get all packages.
     *
     * @return A CompletableFuture that returns a List of Package objects.
     */
    public CompletableFuture<List<Package>> getPackages() {
        if (!platform.isSetup()) {
            CompletableFuture<List<Package>> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        return request("/packages").withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            try {
                JsonArray jsonObject = GSON.fromJson(response.body().string(), JsonArray.class);
                return jsonObject.asList().stream().map(item -> Package.fromJsonObject(item.getAsJsonObject())).collect(Collectors.toList());
            } catch (IOException e) {
                throw new CompletionException(new IOException("Unexpected response " + e.getMessage()));
            }
        });
    }

    /**
     * Sends the current server telemetry to the Tebex API.
     *
     * @return A CompletableFuture that indicates whether the operation was successful.
     */
    public CompletableFuture<Boolean> sendTelemetry() {
        if (!platform.isSetup()) {
            CompletableFuture<Boolean> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        Map<String, Object> serverData = new LinkedHashMap<>();
        Map<String, Object> pluginData = new LinkedHashMap<>();

        // Server data
        serverData.put("platform", platform.getType());
        serverData.put("platform_version", platform.getTelemetry().getServerVersion());
        serverData.put("online_mode", platform.isOnlineMode());

        // Plugin data
        pluginData.put("version", platform.getPluginVersion());

        // Combine and send to Tebex
        Map<String, Object> keenData = new LinkedHashMap<>();
        keenData.put("server", serverData);
        keenData.put("plugin", pluginData);

        return request("https://plugin.buycraft.net/analytics/startup", false).withSecretKey(secretKey).withBody(GSON.toJson(keenData)).sendAsync().thenApply(response -> {
            if(response.code() == 404) {
                throw new CompletionException(new ServerNotFoundException());
            } else if(response.code() != 200) {
                throw new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
            }

            try {
                JsonObject jsonObject = GSON.fromJson(response.body().string(), JsonObject.class);
                return jsonObject.get("success").getAsBoolean();
            } catch (IOException e) {
                platform.error("Failed to send startup analytics", e);
                throw new CompletionException(new IOException("Unexpected response"));
            }
        });
    }

    /**
     * Bans a user from the webstore.
     *
     * @return A CompletableFuture that indicates whether the operation was successful.
     */
    public CompletableFuture<Boolean> createBan(String playerUUID, String ip, String reason) {
        if (!platform.isSetup()) {
            CompletableFuture<Boolean> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("user", playerUUID);
        payload.addProperty("ip", ip);
        payload.addProperty("reason", reason);
        return request("/bans").withSecretKey(secretKey).withBody(GSON.toJson(payload)).sendAsync().thenApply(response -> {
            if(response.code() != 200) {
                CompletionException e = new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
                platform.warning("Failed to process ban for user '" + playerUUID + "'", "Double check that the player identifier is correct and try again.", e);
                return false;
            }

            return true;
        });
    }

    /**
     * Looks up a player's information for this webstore.
     *
     * @param username The player's username or UUID
     * @return A CompletableFuture containing the relevant PlayerLookupInfo.
     */
    public CompletableFuture<PlayerLookupInfo> getPlayerLookupInfo(String username) {
        if (!platform.isSetup()) {
            CompletableFuture<Boolean> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return null;
        }

        return request("/user/" + encodePathSegment(username)).withSecretKey(secretKey).sendAsync().thenApply(response -> {
            if(response.code() != 200 && response.code() != 404 && response.code() != 400) {
                CompletionException e = new CompletionException(new IOException("Unexpected status code (" + response.code() + ")"));
                platform.error("Unexpected failure while looking up player information", e);
                return null;
            }

            try {
                ResponseBody responseBody = response.body();

                if (responseBody != null) {
                    String responseStr = responseBody.string();
                    if (responseStr.equals("[]")) { // can be an empty json array
                        return null;
                    }

                    JsonObject jsonObject = GSON.fromJson(responseStr, JsonObject.class);
                    if (jsonObject.has("error_message")) {
                        throw new CompletionException(new IOException(jsonObject.get("error_message").getAsString()));
                    }

                    return PlayerLookupInfo.fromJsonObject(jsonObject);
                } else { // no response body
                    throw new CompletionException(new IOException("user not found"));
                }

            } catch (IOException e) {
                throw new CompletionException(e);
            }
        });
    }

    private String encodePathSegment(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            throw new CompletionException(e);
        }
    }

    /**
     * Create a new TebexRequest with the plugin base url.
     *
     * @param url The URL to send the request to
     * @return An TebexRequest instance
     */
    public TebexRequest request(String url) {
        return request(url, true);
    }

    /**
     * Create a new TebexRequest with the specified URL.
     *
     * @param url The base URL to send the request to
     * @param useBaseUrl Whether we prefix with the plugin API base
     * @return An TebexRequest instance
     */
    public TebexRequest request(String url, boolean useBaseUrl) {
        return new TebexRequest(useBaseUrl ? "https://plugin.tebex.io" + url : url, HTTP_CLIENT);
    }

    public CompletableFuture<Boolean> sendPluginEvents() {
        if (!platform.isSetup()) {
            CompletableFuture<Boolean> future = new CompletableFuture<>();
            future.completeExceptionally(new ServerNotSetupException());
            return future;
        }

        if (!sendingPluginEvents.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(false);
        }

        try {
            List<PluginEvent> events = platform.getPluginEvents();
            if (events.isEmpty()) {
                sendingPluginEvents.set(false);
                return CompletableFuture.completedFuture(true);
            }
            platform.debug("Sending " + events.size() + " plugin events...");
            return _batchPluginEvents(events, 0, 100).whenComplete((success, error) -> sendingPluginEvents.set(false));
        } catch (RuntimeException e) {
            sendingPluginEvents.set(false);
            throw e;
        }
    }

    private CompletableFuture<Boolean> _batchPluginEvents(List<PluginEvent> events, int offset, int batchSize) {
        List<PluginEvent> batch = events.subList(offset, Math.min(offset + batchSize, events.size()));

        return platform.getSDK().request("https://plugin-logs.tebex.io/events", false)
                .withBody(GSON.toJson(batch), "POST")
                .sendAsync()
                .thenCompose(logsResponse -> {
                    if (!logsResponse.isSuccessful()) {
                        platform.debug("Failed to send plugin events!");
                        if (logsResponse.code() == 413) {
                            platform.debug("Request entity too large for plugin events, reducing batch size.");
                            int newBatchSize = batchSize / 2;
                            if (newBatchSize < 1) {
                                this.platform.error("Server events batch size is too small", new IOException("Batch size too small"));
                                return CompletableFuture.completedFuture(false);
                            }
                            return _batchPluginEvents(events, offset, newBatchSize);
                        } else {
                            ResponseBody responseBody = logsResponse.body();
                            if (responseBody != null) {
                                try {
                                    platform.debug(responseBody.string());
                                } catch (IOException e) {
                                    platform.debug("");
                                }
                            } else {
                                platform.debug("Empty response when sending plugin event");
                            }
                        }
                    } else {
                        platform.debug("Successfully sent plugin events.");
                    }

                    // If successfully sent, clear events that were sent
                    if (logsResponse.isSuccessful()) {
                        if (offset + batchSize >= events.size()) {
                            platform.clearPluginEvents(events);
                            return CompletableFuture.completedFuture(true);
                        } else {
                            return _batchPluginEvents(events, offset + batchSize, batchSize); // Proceed with the next batch
                        }
                    } else { // Did not receive a successful response
                        // dump events to prevent unlimited growth
                        platform.clearPluginEvents(events);
                        return CompletableFuture.completedFuture(false);
                    }
                }).exceptionally(e -> {
                    // any API exception will cause queued events to be dumped
                    platform.clearPluginEvents(events);
                    platform.debug("Failed to send plugin events due to exception. " + e.getMessage());
                    return false;
                });
    }
}
